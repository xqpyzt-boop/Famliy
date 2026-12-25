-- Famliy: pairing, status, location, SOS and usage summaries.
--
-- Access model
--   * Parent: signs in with Supabase Auth. Every parent_* function filters on auth.uid().
--   * Child device: has no account. It exchanges a short-lived pairing code for a random
--     device token. Only the SHA-256 hash of that token is stored here.
--   * No table is readable or writable through the Data API. RLS is on with no policies and
--     all grants are revoked, so the functions below are the only way in.
--
-- Notification text is deliberately absent: only a per-app daily count is accepted.

-- ---------------------------------------------------------------- tables

create table public.children (
    id                  uuid primary key default gen_random_uuid(),
    parent_id           uuid not null references auth.users (id) on delete cascade,
    display_name        text not null check (char_length(display_name) between 1 and 60),
    parent_phone        text check (parent_phone ~ '^\+?[0-9]{5,15}$'),
    device_token_hash   bytea unique,
    paired_at           timestamptz,
    last_seen_at        timestamptz,
    location_sharing    boolean not null default false,
    usage_access        boolean not null default false,
    notification_access boolean not null default false,
    created_at          timestamptz not null default now()
);
create index children_parent_idx on public.children (parent_id);

create table public.pairing_codes (
    child_id   uuid primary key references public.children (id) on delete cascade,
    code_hash  bytea not null unique,
    expires_at timestamptz not null
);

create table public.locations (
    id          bigint generated always as identity primary key,
    child_id    uuid not null references public.children (id) on delete cascade,
    latitude    double precision not null check (latitude between -90 and 90),
    longitude   double precision not null check (longitude between -180 and 180),
    accuracy_m  real check (accuracy_m >= 0),
    recorded_at timestamptz not null
);
create index locations_child_time_idx on public.locations (child_id, recorded_at desc);

create table public.sos_alerts (
    id              uuid primary key default gen_random_uuid(),
    child_id        uuid not null references public.children (id) on delete cascade,
    latitude        double precision check (latitude between -90 and 90),
    longitude       double precision check (longitude between -180 and 180),
    accuracy_m      real check (accuracy_m >= 0),
    created_at      timestamptz not null default now(),
    acknowledged_at timestamptz,
    check ((latitude is null) = (longitude is null))
);
create index sos_child_time_idx on public.sos_alerts (child_id, created_at desc);

create table public.app_activity (
    child_id           uuid not null references public.children (id) on delete cascade,
    day                date not null,
    package_name       text not null check (char_length(package_name) between 1 and 200),
    app_label          text not null check (char_length(app_label) between 1 and 100),
    minutes            integer not null default 0 check (minutes between 0 and 1440),
    notification_count integer not null default 0 check (notification_count between 0 and 100000),
    primary key (child_id, day, package_name)
);

alter table public.children      enable row level security;
alter table public.pairing_codes enable row level security;
alter table public.locations     enable row level security;
alter table public.sos_alerts    enable row level security;
alter table public.app_activity  enable row level security;

revoke all on public.children, public.pairing_codes, public.locations,
              public.sos_alerts, public.app_activity
    from public, anon, authenticated;

-- ---------------------------------------------------------------- internal helpers

create schema famliy_private;
revoke all on schema famliy_private from public;

create function famliy_private.hash(p_value text) returns bytea
language sql immutable strict set search_path = '' as $$
    select sha256(convert_to(p_value, 'UTF8'));
$$;

-- Returns the caller's child row, or raises. Never reveals whether the id exists.
create function famliy_private.own_child(p_child_id uuid) returns public.children
language plpgsql stable set search_path = '' as $$
declare v_child public.children;
begin
    select * into v_child from public.children c
     where c.id = p_child_id and c.parent_id = auth.uid();
    if not found then
        raise exception 'child_not_found' using errcode = 'P0001';
    end if;
    return v_child;
end $$;

create function famliy_private.child_by_token(p_token text) returns uuid
language plpgsql stable set search_path = '' as $$
declare v_id uuid;
begin
    select c.id into v_id from public.children c
     where c.device_token_hash = famliy_private.hash(p_token);
    if v_id is null then
        raise exception 'device_not_paired' using errcode = 'P0001';
    end if;
    return v_id;
end $$;

create function famliy_private.location_json(
    p_lat double precision, p_lng double precision, p_accuracy real, p_at timestamptz
) returns jsonb language sql stable set search_path = '' as $$
    select case when p_lat is null then null else jsonb_build_object(
        'latitude', p_lat, 'longitude', p_lng, 'accuracy_m', p_accuracy,
        'recorded_at', floor(extract(epoch from p_at) * 1000)::bigint) end;
$$;

create function famliy_private.epoch_ms(p_at timestamptz) returns bigint
language sql stable set search_path = '' as $$
    select floor(extract(epoch from p_at) * 1000)::bigint;
$$;

-- ---------------------------------------------------------------- parent functions

create function public.parent_add_child(p_name text, p_phone text default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_id uuid;
begin
    if auth.uid() is null then
        raise exception 'not_signed_in' using errcode = 'P0001';
    end if;
    if (select count(*) from public.children c where c.parent_id = auth.uid()) >= 10 then
        raise exception 'too_many_children' using errcode = 'P0001';
    end if;
    insert into public.children (parent_id, display_name, parent_phone)
    values (auth.uid(), btrim(p_name), nullif(regexp_replace(coalesce(p_phone, ''), '[\s()-]', '', 'g'), ''))
    returning id into v_id;
    return jsonb_build_object('id', v_id);
end $$;

-- Issues one code per child, valid for 15 minutes and usable once. The current device stays
-- paired until the new code is actually used.
create function public.parent_create_pairing_code(p_child_id uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    -- 32 symbols without 0/O and 1/I, so five random bits map to one symbol with no bias.
    c_alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    v_child   public.children := famliy_private.own_child(p_child_id);
    v_random  bytea := uuid_send(gen_random_uuid());
    v_code    text := '';
    v_expires timestamptz := now() + interval '15 minutes';
    v_index   integer;
begin
    -- Bytes 6 and 8 carry the fixed UUID version/variant bits and are skipped.
    foreach v_index in array array[0, 1, 2, 3, 4, 5, 9, 10] loop
        v_code := v_code || substr(c_alphabet, (get_byte(v_random, v_index) & 31) + 1, 1);
    end loop;
    insert into public.pairing_codes (child_id, code_hash, expires_at)
    values (v_child.id, famliy_private.hash(v_code), v_expires)
    on conflict (child_id) do update
       set code_hash = excluded.code_hash, expires_at = excluded.expires_at;
    return jsonb_build_object('code', v_code, 'expires_at', famliy_private.epoch_ms(v_expires));
end $$;

create function public.parent_overview() returns jsonb
language sql stable security definer set search_path = '' as $$
    select coalesce(jsonb_agg(jsonb_build_object(
        'id', c.id,
        'name', c.display_name,
        'paired', c.device_token_hash is not null,
        'paired_at', famliy_private.epoch_ms(c.paired_at),
        'last_seen_at', famliy_private.epoch_ms(c.last_seen_at),
        'location_sharing', c.location_sharing,
        'usage_access', c.usage_access,
        'notification_access', c.notification_access,
        'location', l.value,
        'open_sos', coalesce(s.value, '[]'::jsonb)
    ) order by c.created_at), '[]'::jsonb)
    from public.children c
    left join lateral (
        select famliy_private.location_json(x.latitude, x.longitude, x.accuracy_m, x.recorded_at) as value
          from public.locations x where x.child_id = c.id
         order by x.recorded_at desc limit 1
    ) l on true
    left join lateral (
        select jsonb_agg(jsonb_build_object(
                   'id', a.id,
                   'created_at', famliy_private.epoch_ms(a.created_at),
                   'location', famliy_private.location_json(a.latitude, a.longitude, a.accuracy_m, a.created_at)
               ) order by a.created_at desc) as value
          from public.sos_alerts a where a.child_id = c.id and a.acknowledged_at is null
    ) s on true
    where c.parent_id = auth.uid();
$$;

create function public.parent_activity(p_child_id uuid, p_day date) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_child public.children := famliy_private.own_child(p_child_id);
begin
    return (
        select coalesce(jsonb_agg(jsonb_build_object(
            'package', a.package_name, 'label', a.app_label,
            'minutes', a.minutes, 'notifications', a.notification_count
        ) order by a.minutes desc, a.notification_count desc, a.app_label), '[]'::jsonb)
        from public.app_activity a where a.child_id = v_child.id and a.day = p_day
    );
end $$;

create function public.parent_acknowledge_sos(p_sos_id uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
    update public.sos_alerts a set acknowledged_at = coalesce(a.acknowledged_at, now())
      from public.children c
     where a.id = p_sos_id and c.id = a.child_id and c.parent_id = auth.uid();
    if not found then
        raise exception 'sos_not_found' using errcode = 'P0001';
    end if;
    return jsonb_build_object('ok', true);
end $$;

-- Deletes the child and everything stored for them.
create function public.parent_remove_child(p_child_id uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_child public.children := famliy_private.own_child(p_child_id);
begin
    delete from public.children c where c.id = v_child.id;
    return jsonb_build_object('ok', true);
end $$;

-- ---------------------------------------------------------------- child device functions

create function public.child_pair(p_code text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    v_child_id uuid;
    v_child    public.children;
    v_token    text := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');
begin
    delete from public.pairing_codes where expires_at <= now();
    delete from public.pairing_codes p
     where p.code_hash = famliy_private.hash(upper(regexp_replace(coalesce(p_code, ''), '[\s-]', '', 'g')))
    returning p.child_id into v_child_id;
    if v_child_id is null then
        raise exception 'invalid_pairing_code' using errcode = 'P0001';
    end if;
    update public.children c
       set device_token_hash = famliy_private.hash(v_token), paired_at = now(), last_seen_at = now(),
           location_sharing = false, usage_access = false, notification_access = false
     where c.id = v_child_id
    returning * into v_child;
    return jsonb_build_object('token', v_token, 'child_name', v_child.display_name,
                              'parent_phone', v_child.parent_phone);
end $$;

-- p_activity: [{"package": "...", "label": "...", "minutes": 12, "notifications": 3}, ...]
-- The values are running totals for the day, so a repeated sync is harmless. Any other key,
-- such as message text, is ignored and never stored.
create function public.child_sync(
    p_token text, p_day date, p_activity jsonb,
    p_location_sharing boolean, p_usage_access boolean, p_notification_access boolean
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_child_id uuid := famliy_private.child_by_token(p_token);
begin
    if p_day not between (now() - interval '2 days')::date and (now() + interval '1 day')::date then
        raise exception 'invalid_day' using errcode = 'P0001';
    end if;
    if jsonb_typeof(p_activity) is distinct from 'array' or jsonb_array_length(p_activity) > 300 then
        raise exception 'invalid_activity' using errcode = 'P0001';
    end if;

    insert into public.app_activity (child_id, day, package_name, app_label, minutes, notification_count)
    select distinct on (item ->> 'package')
           v_child_id, p_day, item ->> 'package',
           left(coalesce(nullif(btrim(item ->> 'label'), ''), item ->> 'package'), 100),
           least(greatest(coalesce((item ->> 'minutes')::integer, 0), 0), 1440),
           least(greatest(coalesce((item ->> 'notifications')::integer, 0), 0), 100000)
      from jsonb_array_elements(p_activity) as item
     where char_length(item ->> 'package') between 1 and 200
    on conflict (child_id, day, package_name) do update
       set app_label = excluded.app_label,
           minutes = greatest(public.app_activity.minutes, excluded.minutes),
           notification_count = greatest(public.app_activity.notification_count, excluded.notification_count);

    update public.children c
       set last_seen_at = now(), location_sharing = coalesce(p_location_sharing, false),
           usage_access = coalesce(p_usage_access, false),
           notification_access = coalesce(p_notification_access, false)
     where c.id = v_child_id;

    -- Retention: positions one week, activity a month, handled alerts three months.
    delete from public.locations l where l.child_id = v_child_id and l.recorded_at < now() - interval '7 days';
    delete from public.app_activity a where a.child_id = v_child_id and a.day < (now() - interval '30 days')::date;
    delete from public.sos_alerts s where s.child_id = v_child_id
       and s.acknowledged_at is not null and s.created_at < now() - interval '90 days';

    return jsonb_build_object('ok', true, 'parent_phone',
        (select c.parent_phone from public.children c where c.id = v_child_id));
end $$;

create function public.child_report_location(
    p_token text, p_latitude double precision, p_longitude double precision,
    p_accuracy_m real, p_recorded_at bigint
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    v_child_id uuid := famliy_private.child_by_token(p_token);
    -- A wrong device clock must not pin a position in the future.
    v_at timestamptz := least(to_timestamp(p_recorded_at / 1000.0), now());
begin
    insert into public.locations (child_id, latitude, longitude, accuracy_m, recorded_at)
    values (v_child_id, p_latitude, p_longitude, p_accuracy_m, v_at);
    update public.children c set last_seen_at = now(), location_sharing = true where c.id = v_child_id;
    return jsonb_build_object('ok', true);
end $$;

-- Turning sharing off also removes the positions already stored.
create function public.child_stop_location(p_token text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_child_id uuid := famliy_private.child_by_token(p_token);
begin
    delete from public.locations l where l.child_id = v_child_id;
    update public.children c set last_seen_at = now(), location_sharing = false where c.id = v_child_id;
    return jsonb_build_object('ok', true);
end $$;

-- Location is optional: an alert must never wait for, or fail because of, a GPS fix. The device
-- sends the alert at once and calls again with the same p_triggered_at when it has a position.
-- p_triggered_at is when the button was pressed, so an alert delayed by a lost connection
-- shows its true time. Repeated taps within a minute update the same open alert.
create function public.child_send_sos(
    p_token text, p_triggered_at bigint, p_latitude double precision default null,
    p_longitude double precision default null, p_accuracy_m real default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    v_child_id uuid := famliy_private.child_by_token(p_token);
    v_at timestamptz := least(to_timestamp(p_triggered_at / 1000.0), now());
    v_id uuid;
begin
    -- Serialises simultaneous taps from the same device.
    update public.children c set last_seen_at = now() where c.id = v_child_id;
    update public.sos_alerts s
       set latitude = coalesce(p_latitude, s.latitude), longitude = coalesce(p_longitude, s.longitude),
           accuracy_m = coalesce(p_accuracy_m, s.accuracy_m)
     where s.id = (select x.id from public.sos_alerts x
                    where x.child_id = v_child_id
                      and (x.created_at = v_at
                           or (x.acknowledged_at is null
                               and x.created_at between v_at - interval '1 minute' and v_at))
                    order by x.created_at desc limit 1)
    returning s.id into v_id;
    if v_id is null then
        insert into public.sos_alerts (child_id, latitude, longitude, accuracy_m, created_at)
        values (v_child_id, p_latitude, p_longitude, p_accuracy_m, coalesce(v_at, now()))
        returning id into v_id;
    end if;
    return jsonb_build_object('id', v_id);
end $$;

-- Lets the child's screen say that the parent has seen the alert.
create function public.child_sos_status(p_token text, p_sos_id uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare v_child_id uuid := famliy_private.child_by_token(p_token);
begin
    return jsonb_build_object('acknowledged', exists (
        select 1 from public.sos_alerts s
         where s.id = p_sos_id and s.child_id = v_child_id and s.acknowledged_at is not null));
end $$;

-- ---------------------------------------------------------------- function privileges

revoke execute on all functions in schema famliy_private from public;
revoke execute on all functions in schema public from public, anon, authenticated;

grant execute on function
    public.parent_add_child(text, text),
    public.parent_create_pairing_code(uuid),
    public.parent_overview(),
    public.parent_activity(uuid, date),
    public.parent_acknowledge_sos(uuid),
    public.parent_remove_child(uuid)
to authenticated;

grant execute on function
    public.child_pair(text),
    public.child_sync(text, date, jsonb, boolean, boolean, boolean),
    public.child_report_location(text, double precision, double precision, real, bigint),
    public.child_stop_location(text),
    public.child_send_sos(text, bigint, double precision, double precision, real),
    public.child_sos_status(text, uuid)
to anon;
