-- Run through backend/tests/run.sh. Any failed check aborts with a non-zero exit code.
\set ON_ERROR_STOP on

create schema t;
grant usage on schema t to anon, authenticated;
create table t.kv (k text primary key, v text);
grant all on t.kv to anon, authenticated;

create function t.ok(p_condition boolean, p_name text) returns void language plpgsql as $$
begin
    if p_condition is not true then raise exception 'FAILED: %', p_name; end if;
    raise notice 'ok: %', p_name;
end $$;

create function t.fails(p_sql text, p_message text, p_name text) returns void language plpgsql as $$
begin
    begin
        execute p_sql;
    exception when others then
        if sqlerrm like '%' || p_message || '%' then raise notice 'ok: %', p_name; return; end if;
        raise exception 'FAILED: % (got: %)', p_name, sqlerrm;
    end;
    raise exception 'FAILED: % (no error raised)', p_name;
end $$;

create function t.put(p_k text, p_v text) returns void language sql as $$
    insert into t.kv values (p_k, p_v) on conflict (k) do update set v = excluded.v;
$$;
create function t.get(p_k text) returns text language sql stable as $$ select v from t.kv where k = p_k $$;

insert into auth.users (id, email) values
    ('00000000-0000-0000-0000-00000000000a', 'parent-a@example.com'),
    ('00000000-0000-0000-0000-00000000000b', 'parent-b@example.com');

-- ---------- parent A adds a child and gets a code
set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.ok(public.parent_overview() = '[]'::jsonb, 'overview starts empty');
select t.put('child', public.parent_add_child('  أحمد ', '+964 770-000-0000') ->> 'id');
select t.fails($$select public.parent_add_child('', null)$$, 'check constraint', 'empty name is rejected');
select t.fails($$select public.parent_add_child('x', 'abc')$$, 'check constraint', 'bad phone is rejected');
select t.ok(public.parent_overview() -> 0 @> '{"paired":false,"paired_at":null}', 'new child is not paired');
select t.put('code1', public.parent_create_pairing_code(t.get('child')::uuid) ->> 'code');
select t.put('code', public.parent_create_pairing_code(t.get('child')::uuid) ->> 'code');
select t.ok(t.get('code') ~ '^[A-HJ-NP-Z2-9]{8}$', 'code has 8 unambiguous symbols');

-- ---------- direct table access is closed to everyone
select t.fails('select * from public.children', 'permission denied', 'parent cannot read tables directly');
select t.fails('select famliy_private.hash(''x'')', 'permission denied', 'helpers are not callable');
select t.fails($$select public.child_pair('x')$$, 'permission denied', 'a parent session cannot call child functions');
set role anon;
set request.jwt.claim.sub = '';
select t.fails('select * from public.locations', 'permission denied', 'anon cannot read tables directly');
select t.fails('select public.parent_overview()', 'permission denied', 'anon cannot call parent functions');

-- ---------- pairing
select t.fails($$select public.child_pair('AAAAAAAA')$$, 'invalid_pairing_code', 'wrong code is rejected');
select t.fails($$select public.child_pair(null)$$, 'invalid_pairing_code', 'null code is rejected');
select t.fails(format('select public.child_pair(%L)', t.get('code1')), 'invalid_pairing_code', 'a newer code replaces the old one');
select t.put('pair', public.child_pair(lower(substr(t.get('code'), 1, 4)) || '-' || substr(t.get('code'), 5))::text);
select t.put('token', t.get('pair')::jsonb ->> 'token');
select t.ok(t.get('pair')::jsonb ->> 'child_name' = 'أحمد', 'pairing accepts lower case and a dash, returns the name');
select t.ok(t.get('pair')::jsonb ->> 'parent_phone' = '+9647700000000', 'phone is normalised');
select t.ok(length(t.get('token')) = 64, 'token is 64 hex characters');
select t.fails(format('select public.child_pair(%L)', t.get('code')), 'invalid_pairing_code', 'a code works only once');
select t.fails($$select public.child_send_sos('nope', 0)$$, 'device_not_paired', 'unknown token is rejected');
select t.fails($$select public.child_send_sos(null, 0)$$, 'device_not_paired', 'null token is rejected');

-- ---------- sync, location, SOS
select public.child_sync(t.get('token'), current_date,
    '[{"package":"com.whatsapp","label":"WhatsApp","minutes":30,"notifications":7,"text":"private words"},
      {"package":"com.game","label":"","minutes":9999},{"label":"no package"}]', true, true, true);
select public.child_sync(t.get('token'), current_date,
    '[{"package":"com.whatsapp","label":"WhatsApp","minutes":25,"notifications":9}]', true, true, false);
select t.fails(format('select public.child_sync(%L, current_date - 30, ''[]'', true, true, true)', t.get('token')),
    'invalid_day', 'old days are rejected');
select t.fails(format('select public.child_sync(%L, current_date, ''{}'', true, true, true)', t.get('token')),
    'invalid_activity', 'activity must be a list');
select public.child_report_location(t.get('token'), 33.31, 44.36, 12, (extract(epoch from now()) * 1000)::bigint - 60000);
select public.child_report_location(t.get('token'), 33.32, 44.37, 10, (extract(epoch from now()) * 1000)::bigint + 86400000);
select t.fails(format('select public.child_report_location(%L, 91, 0, 1, 0)', t.get('token')), 'check constraint', 'impossible latitude is rejected');
select t.put('tap', ((extract(epoch from now()) * 1000)::bigint - 3600000)::text);
select t.put('sos', public.child_send_sos(t.get('token'), t.get('tap')::bigint) ->> 'id');
select t.ok(public.child_send_sos(t.get('token'), t.get('tap')::bigint, 33.33, 44.38, 5) ->> 'id' = t.get('sos'), 'the position is added to the same alert');
select t.ok(public.child_send_sos(t.get('token'), t.get('tap')::bigint + 20000) ->> 'id' = t.get('sos'), 'a second tap within a minute does not open another alert');
select t.ok(public.child_sos_status(t.get('token'), t.get('sos')::uuid) ->> 'acknowledged' = 'false', 'alert starts unacknowledged');

-- ---------- parent B sees and touches nothing
set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000b';
select t.ok(public.parent_overview() = '[]'::jsonb, 'another parent sees no children');
select t.fails(format('select public.parent_activity(%L, current_date)', t.get('child')), 'child_not_found', 'another parent cannot read activity');
select t.fails(format('select public.parent_create_pairing_code(%L)', t.get('child')), 'child_not_found', 'another parent cannot create a code');
select t.fails(format('select public.parent_acknowledge_sos(%L)', t.get('sos')), 'sos_not_found', 'another parent cannot close an alert');
select t.fails(format('select public.parent_remove_child(%L)', t.get('child')), 'child_not_found', 'another parent cannot delete');

-- ---------- parent A sees everything
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.put('overview', public.parent_overview()::text);
select t.ok(jsonb_array_length(t.get('overview')::jsonb) = 1, 'parent sees one child');
select t.ok((t.get('overview')::jsonb #>> '{0,location,latitude}')::numeric = 33.32, 'latest position wins');
select t.ok((t.get('overview')::jsonb #>> '{0,location,recorded_at}')::bigint <= (extract(epoch from clock_timestamp()) * 1000)::bigint, 'a future device clock is clamped');
select t.ok((t.get('overview')::jsonb #>> '{0,open_sos,0,location,latitude}')::numeric = 33.33, 'open alert carries its position');
select t.ok((t.get('overview')::jsonb #>> '{0,open_sos,0,created_at}')::bigint = t.get('tap')::bigint, 'a delayed alert keeps the time it was pressed');
select t.ok(t.get('overview')::jsonb #>> '{0,notification_access}' = 'false', 'a revoked permission is visible to the parent');
select t.put('activity', public.parent_activity(t.get('child')::uuid, current_date)::text);
select t.ok(jsonb_array_length(t.get('activity')::jsonb) = 2, 'entries without a package are skipped');
select t.ok(t.get('activity')::jsonb @> '[{"package":"com.whatsapp","minutes":30,"notifications":9}]', 'daily totals never go backwards');
select t.ok(t.get('activity')::jsonb @> '[{"package":"com.game","label":"com.game","minutes":1440}]', 'minutes are capped at one day');
select t.ok(t.get('activity') not like '%private words%', 'notification text is not returned');
select public.parent_acknowledge_sos(t.get('sos')::uuid);
select t.ok(public.parent_overview() #> '{0,open_sos}' = '[]'::jsonb, 'acknowledged alert is no longer open');

-- ---------- child sees the acknowledgement and stops sharing
set role anon;
set request.jwt.claim.sub = '';
select t.ok(public.child_sos_status(t.get('token'), t.get('sos')::uuid) ->> 'acknowledged' = 'true', 'child sees the acknowledgement');
select t.ok(public.child_send_sos(t.get('token'), t.get('tap')::bigint, 33.34, 44.38, 5) ->> 'id' = t.get('sos'), 'a late position does not reopen an acknowledged alert');
select t.ok(public.child_send_sos(t.get('token'), t.get('tap')::bigint + 30000) ->> 'id' <> t.get('sos'), 'pressing again after an acknowledgement opens a new alert');
select public.child_stop_location(t.get('token'));

-- ---------- a phone whose clock runs five minutes ahead
select t.put('ahead', ((extract(epoch from now()) * 1000)::bigint + 300000)::text);
select t.put('sos_ahead', public.child_send_sos(t.get('token'), t.get('ahead')::bigint) ->> 'id');
set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.ok((public.parent_overview() #>> '{0,open_sos,0,created_at}')::bigint <= (extract(epoch from clock_timestamp()) * 1000)::bigint, 'an alert is never from the future');
select public.parent_acknowledge_sos(t.get('sos_ahead')::uuid);
set role anon;
set request.jwt.claim.sub = '';
select t.ok(public.child_send_sos(t.get('token'), t.get('ahead')::bigint, 33.35, 44.38, 5) ->> 'id' = t.get('sos_ahead'), 'its late position does not open a second alert either');
select t.ok(public.child_send_sos(t.get('token'), t.get('ahead')::bigint + 1000) ->> 'id' <> t.get('sos_ahead'), 'but the next press does');

-- ---------- text is nowhere in the database; codes and tokens are hashed
reset role;
select t.ok((select count(*) from public.locations) = 0, 'stopping removes stored positions');
select t.ok(not exists (select 1 from public.app_activity a where a::text like '%private words%'), 'notification text is never stored');
select t.ok(not exists (select 1 from public.children c where c::text like '%' || t.get('token') || '%'), 'the token is stored only as a hash');

-- ---------- expiry, re-pairing, removal
set role authenticated;
set request.jwt.claim.sub = '00000000-0000-0000-0000-00000000000a';
select t.put('code', public.parent_create_pairing_code(t.get('child')::uuid) ->> 'code');
reset role;
update public.pairing_codes set expires_at = now() - interval '1 second';
set role anon;
select t.fails(format('select public.child_pair(%L)', t.get('code')), 'invalid_pairing_code', 'an expired code is rejected');
select t.ok(public.child_stop_location(t.get('token')) ->> 'ok' = 'true', 'an unused code leaves the old device paired');
set role authenticated;
select t.put('code', public.parent_create_pairing_code(t.get('child')::uuid) ->> 'code');
set role anon;
select t.put('token2', public.child_pair(t.get('code')) ->> 'token');
select t.fails(format('select public.child_send_sos(%L, 0)', t.get('token')), 'device_not_paired', 'pairing a new phone disconnects the old one');
set role authenticated;
select public.parent_remove_child(t.get('child')::uuid);
reset role;
select t.ok((select count(*) from public.sos_alerts) + (select count(*) from public.app_activity) = 0, 'removing a child removes all data');

-- ---------- nothing was left callable by accident
select t.ok(not exists (
    select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'public'
       and ((p.proname like 'parent\_%' and has_function_privilege('anon', p.oid, 'execute'))
         or (p.proname like 'child\_%' and has_function_privilege('authenticated', p.oid, 'execute')))
), 'function privileges are exactly split between roles');
select t.ok(not exists (
    select 1 from pg_class c join pg_namespace n on n.oid = c.relnamespace
     where n.nspname = 'public' and c.relkind = 'r'
       and (not c.relrowsecurity or has_table_privilege('anon', c.oid, 'select,insert,update,delete')
            or has_table_privilege('authenticated', c.oid, 'select,insert,update,delete'))
), 'every table has RLS and no direct grants');
