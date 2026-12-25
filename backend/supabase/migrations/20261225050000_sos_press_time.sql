-- An alert is recognised by the time of its press exactly as the phone sent it. created_at is not
-- enough: it is capped at the server's time, so with a phone whose clock runs ahead it differs from
-- call to call, and a position that arrived after the parent had answered opened a second alert.

alter table public.sos_alerts add column pressed_at timestamptz;

create or replace function public.child_send_sos(
    p_token text, p_triggered_at bigint, p_latitude double precision default null,
    p_longitude double precision default null, p_accuracy_m real default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    v_child_id uuid := famliy_private.child_by_token(p_token);
    v_pressed_at timestamptz := to_timestamp(p_triggered_at / 1000.0);
    v_at timestamptz := least(v_pressed_at, now());
    v_id uuid;
begin
    -- Serialises simultaneous calls from the same device.
    update public.children c set last_seen_at = now() where c.id = v_child_id;
    update public.sos_alerts s
       set latitude = coalesce(p_latitude, s.latitude), longitude = coalesce(p_longitude, s.longitude),
           accuracy_m = coalesce(p_accuracy_m, s.accuracy_m), pressed_at = coalesce(v_pressed_at, s.pressed_at)
     where s.id = (select x.id from public.sos_alerts x
                    where x.child_id = v_child_id
                      and (x.pressed_at = v_pressed_at or x.created_at = v_at
                           or (x.acknowledged_at is null
                               and x.created_at between v_at - interval '1 minute' and v_at))
                    order by (x.pressed_at is not distinct from v_pressed_at) desc, x.created_at desc limit 1)
    returning s.id into v_id;
    if v_id is null then
        insert into public.sos_alerts (child_id, latitude, longitude, accuracy_m, created_at, pressed_at)
        values (v_child_id, p_latitude, p_longitude, p_accuracy_m, coalesce(v_at, now()), v_pressed_at)
        returning id into v_id;
    end if;
    return jsonb_build_object('id', v_id);
end $$;
