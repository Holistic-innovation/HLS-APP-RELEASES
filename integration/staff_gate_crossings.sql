create table hls_staff.school_gate(school_id uuid primary key,lat float8 not null,lon float8 not null,revision uuid not null);
create table hls_staff.gate_events(id uuid primary key,school_id uuid not null,member_id uuid not null,device_id uuid not null,shift_id uuid not null,direction text not null check(direction in ('entry','exit')),seen_at timestamptz not null,expires_at timestamptz not null);
alter table hls_staff.school_gate enable row level security;
alter table hls_staff.gate_events enable row level security;
revoke all on hls_staff.school_gate,hls_staff.gate_events from public,anon,authenticated;
create index on hls_staff.gate_events(school_id,seen_at desc);
select cron.schedule('hls-expire-gate-events','27 * * * *','delete from hls_staff.gate_events where expires_at<=now()');
do $guard$ begin if pg_get_functiondef('hls_staff.pilot_request(uuid,uuid,text,text,jsonb)'::regprocedure) is distinct from $old$CREATE OR REPLACE FUNCTION hls_staff.pilot_request(p_school uuid, p_device uuid, p_proof text, p_action text, p_data jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; u uuid:=auth.uid(); sid uuid; m uuid; app uuid; t timestamptz:=clock_timestamp(); mgr boolean; admin boolean; person uuid; rid uuid; cat text; target uuid; target_person uuid; target_role text; j jsonb; p hls_staff.policy%rowtype; req hls_staff.assistance_requests%rowtype;
begin
 if p_data is null or jsonb_typeof(p_data)<>'object' or octet_length(p_data::text)>4096 then raise exception 'Invalid request';end if;
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 m:=(ctx->>'membership_id')::uuid; sid:=(auth.jwt()->>'session_id')::uuid;
 mgr:=(ctx->'roles') ?| array['school_admin','principal','headteacher'];admin:=(ctx->'roles') ? 'school_admin';
 select ma.person_id,a.id into person,app from public.managed_accounts ma join public.user_app_entitlements e on e.school_id=ma.school_id and e.person_id=ma.person_id and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) join public.app_registry a on a.id=e.app_id and a.code='HAI-STAFF-PILOT' and a.status='pilot' join public.school_apps sa on sa.school_id=ma.school_id and sa.app_id=a.id and sa.status='pilot' where ma.school_id=p_school and ma.auth_user_id=u and ma.status='active' and ma.activated_at is not null limit 1;
 if app is null or length(coalesce(p_proof,'')) not between 24 and 300 or not exists(select 1 from public.devices d join public.device_app_installations i on i.device_id=d.id and i.app_id=app and i.install_status='active' where d.id=p_device and d.school_id=p_school and d.owner_user_id=u and d.trust_status='trusted' and d.revoked_at is null and d.device_key_hash=encode(sha256(convert_to(p_proof,'UTF8')),'hex')) then raise exception 'Approved pilot access and trusted installation required' using errcode='42501';end if;
 j:=public.enforce_holistic_session_policy(u,sid,'HAI-STAFF-PILOT');if not coalesce((j->>'allowed')::boolean,false) then raise exception 'Fresh sign-in required' using errcode='42501';end if;
 if p_action='home' then
  select * into p from hls_staff.policy where school_id=p_school;
  return jsonb_build_object('roles',ctx->'roles','tracking_enabled',coalesce(p.enabled,false),'live_enabled',coalesce(p.live_presence_enabled,false),'manager',mgr,'administrator',admin,'notice_version',p.notice_version,'inbox',public.academy_staff_gateway_v4(u,p_school,'inbox','{}'::jsonb));
 elsif p_action='board' then
  if not mgr then raise exception 'Access denied' using errcode='42501';end if;
  return hls_staff.campus_live_request(p_school,'board','{}'::jsonb);
 elsif p_action='my_schedule' then return public.academy_staff_gateway_v4(u,p_school,'my_schedule','{}'::jsonb);
 elsif p_action='my_status' then return hls_staff.campus_live_request(p_school,'my_status','{}'::jsonb);
 elsif p_action='campus_config' then return hls_staff.mobile_context(p_school,p_device);
 elsif p_action='publish_presence' then
  return hls_staff.campus_live_request(p_school,'publish',p_data||jsonb_build_object('device_id',p_device,'device_proof',p_proof));
 elsif p_action='pause_presence' then return hls_staff.campus_live_request(p_school,'pause','{}'::jsonb);
 elsif p_action='offline_attendance' then
  if not ((ctx->'roles') ? 'teacher') then raise exception 'Teacher role required' using errcode='42501';end if;
  select * into p from hls_staff.policy where school_id=p_school and enabled;
  if not found or p_data->>'notice_version' is distinct from p.notice_version or p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Current policy acknowledgement required';end if;
  if p_data->>'kind' is null or p_data->>'kind' not in ('arrival','departure','temporary_exit','return') or not exists(select 1 from hls_staff.shifts sh where sh.school_id=p_school and sh.membership_id=m and sh.id=(p_data->>'shift_id')::uuid and (p_data->>'captured_at')::timestamptz>=sh.starts_at and (p_data->>'captured_at')::timestamptz<=sh.ends_at) then raise exception 'Invalid shift or attendance type';end if;
  if p_data ?| array['lat','lon','latitude','longitude','accuracy','accuracy_m'] then raise exception 'Offline records must not include location coordinates';end if;
  if ((p_data->>'captured_at')::timestamptz at time zone p.timezone)::time<p.work_start or ((p_data->>'captured_at')::timestamptz at time zone p.timezone)::time>=p.work_end then raise exception 'Outside approved work hours';end if;
  return public.academy_staff_gateway_v4(u,p_school,'attendance',jsonb_build_object('id',p_data->>'id','shift_id',p_data->>'shift_id','captured_at',p_data->>'captured_at','kind',p_data->>'kind','notice_version',p.notice_version,'source','offline','device_id',p_device,'device_proof',p_proof));
 elsif p_action in ('my_records','request_exit','return_request','lesson_start','lesson_end','qr_redeem') then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action in ('dashboard','review_exit','review_event','review_lesson','correct_event','qr_issue','qr_confirm','staff_roster','schedule_shift','schedule_lesson','report','alerts','relief_candidates','retention_review','config_read') and mgr then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action in ('staff_roster','schedule_shift') and mgr then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='config_read' and admin then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='enable_campus' and admin then
  perform pg_advisory_xact_lock(hashtextextended(p_school::text,1));
  if not exists(select 1 from hls_staff.policy where school_id=p_school and enabled) then
   perform hls_staff.authenticated_request(p_school,'activate_tracking',p_data);
  end if;
  return hls_staff.campus_live_request(p_school,'configure',p_data||jsonb_build_object('enabled',true));
 elsif p_action='pause_campus' and admin then
  return hls_staff.campus_live_request(p_school,'configure',jsonb_build_object('enabled',false));
 elsif p_action='config_draft' and admin then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='pilot_roster' and admin then
  return coalesce((select jsonb_agg(to_jsonb(q) order by q.display_name) from (select distinct mem.id as membership_id,coalesce(pr.display_name,'Staff member') as display_name,exists(select 1 from public.managed_accounts ma join public.user_app_entitlements e on e.school_id=ma.school_id and e.person_id=ma.person_id and e.app_id=app and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) where ma.school_id=p_school and ma.auth_user_id=mem.user_id and ma.status='active') as pilot_approved from hls_staff.academy_memberships mem join hls_staff.academy_roles r on r.school_id=mem.school_id and r.membership_id=mem.id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where mem.school_id=p_school and mem.state='active')q),'[]'::jsonb);
 elsif p_action='approve_pilot_member' and admin then
  target:=(p_data->>'membership_id')::uuid;
  if p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Explicit confirmation required';end if;
  select ma.person_id,case when exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=target and r.role in ('school_admin','principal','headteacher')) then 'admin' else 'teacher' end into target_person,target_role from hls_staff.academy_memberships mem join public.managed_accounts ma on ma.school_id=mem.school_id and ma.auth_user_id=mem.user_id and ma.status='active' and ma.activated_at is not null where mem.id=target and mem.school_id=p_school and mem.state='active' and exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=target) and exists(select 1 from public.user_app_entitlements e join public.app_registry a on a.id=e.app_id join public.school_apps sa on sa.school_id=e.school_id and sa.app_id=e.app_id and sa.status in ('enabled','pilot') where e.school_id=p_school and e.person_id=ma.person_id and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) and a.code in ('HAI-TEACHER','HAI-PRINCIPAL','HAI-ADMINISTRATOR')) limit 1;
  if target_person is null then raise exception 'Existing approved staff account required';end if;
  insert into public.user_app_entitlements(school_id,person_id,app_id,entitlement_role,approval_status,approved_by,approved_at,expires_at,settings) values(p_school,target_person,app,target_role,'approved',u,t,t+interval '30 days','{"pilot_only":true}'::jsonb) on conflict do nothing;
  insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'pilot',target,'pilot_access_requested','Administrator selected existing staff for pilot access');
  return jsonb_build_object('status','check_roster_for_approval');
 elsif p_action='request_assistance' then
  -- Manual assistance request, no location collected or dispatched. Can be used even when monitoring is disabled.
  rid:=(p_data->>'id')::uuid;cat:=p_data->>'category';
  if rid is null or cat is null or cat not in ('medical','security','other') or p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Explicit request and category required';end if;
  perform pg_advisory_xact_lock(hashtextextended(m::text,25));
  select * into req from hls_staff.assistance_requests where id=rid;
  if found then if req.school_id<>p_school or req.membership_id<>m or req.category<>cat then raise exception 'Conflicting request';end if;return jsonb_build_object('id',rid,'state',req.state);end if;
  select * into req from hls_staff.assistance_requests where school_id=p_school and membership_id=m and state in ('open','acknowledged');
  if found then return jsonb_build_object('id',req.id,'state',req.state);end if;
  insert into hls_staff.assistance_requests(id,school_id,membership_id,category) values(rid,p_school,m,cat);
  insert into hls_staff.notifications(school_id,recipient_membership_id,title,body,notification_kind)
  select p_school,x.id,'Staff assistance requested','A staff member requested assistance. Review the safety inbox immediately. This is not emergency dispatch.','staff_assistance' from hls_staff.academy_memberships x where x.school_id=p_school and x.state='active' and exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=x.id and r.role in ('school_admin','principal','headteacher'));
  return jsonb_build_object('id',rid,'state','open');
 elsif p_action='assistance_inbox' then
  return coalesce((select jsonb_agg(to_jsonb(q) order by q.created_at desc) from (select a.id,a.category,a.state,a.created_at,coalesce(pr.display_name,'Staff member') as display_name from hls_staff.assistance_requests a join hls_staff.academy_memberships mem on mem.school_id=a.school_id and mem.id=a.membership_id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where a.school_id=p_school and (mgr or a.membership_id=m) and a.created_at>t-interval '30 days' order by a.created_at desc limit 100)q),'[]'::jsonb);
 elsif p_action in ('acknowledge_assistance','resolve_assistance') and mgr then
  rid:=(p_data->>'id')::uuid;
  if p_action='acknowledge_assistance' then update hls_staff.assistance_requests set state='acknowledged',acknowledged_by=m,acknowledged_at=t where school_id=p_school and id=rid and state='open' returning * into req;
  else update hls_staff.assistance_requests set state='resolved',resolved_by=m,resolved_at=t where school_id=p_school and id=rid and state='acknowledged' returning * into req;end if;
  if not found then raise exception 'Request not eligible';end if;
  insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'assistance',rid,p_action,'Management response recorded');
  insert into hls_staff.notifications(school_id,recipient_membership_id,title,body,notification_kind) values(p_school,req.membership_id,'Assistance request updated','Your assistance request status: '||req.state||'. Contact management directly if still urgent.','staff_assistance_status');
  return jsonb_build_object('id',rid,'state',req.state);
 end if;
 raise exception 'Action not permitted' using errcode='42501';
end $function$
$old$ then raise exception 'Concurrent change'; end if; end $guard$;
CREATE OR REPLACE FUNCTION hls_staff.pilot_request(p_school uuid, p_device uuid, p_proof text, p_action text, p_data jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; u uuid:=auth.uid(); sid uuid; m uuid; app uuid; t timestamptz:=clock_timestamp(); mgr boolean; admin boolean; person uuid; rid uuid; cat text; target uuid; target_person uuid; target_role text; j jsonb; p hls_staff.policy%rowtype; req hls_staff.assistance_requests%rowtype;
begin
 if p_data is null or jsonb_typeof(p_data)<>'object' or octet_length(p_data::text)>4096 then raise exception 'Invalid request';end if;
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 m:=(ctx->>'membership_id')::uuid; sid:=(auth.jwt()->>'session_id')::uuid;
 mgr:=(ctx->'roles') ?| array['school_admin','principal','headteacher'];admin:=(ctx->'roles') ? 'school_admin';
 select ma.person_id,a.id into person,app from public.managed_accounts ma join public.user_app_entitlements e on e.school_id=ma.school_id and e.person_id=ma.person_id and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) join public.app_registry a on a.id=e.app_id and a.code='HAI-STAFF-PILOT' and a.status='pilot' join public.school_apps sa on sa.school_id=ma.school_id and sa.app_id=a.id and sa.status='pilot' where ma.school_id=p_school and ma.auth_user_id=u and ma.status='active' and ma.activated_at is not null limit 1;
 if app is null or length(coalesce(p_proof,'')) not between 24 and 300 or not exists(select 1 from public.devices d join public.device_app_installations i on i.device_id=d.id and i.app_id=app and i.install_status='active' where d.id=p_device and d.school_id=p_school and d.owner_user_id=u and d.trust_status='trusted' and d.revoked_at is null and d.device_key_hash=encode(sha256(convert_to(p_proof,'UTF8')),'hex')) then raise exception 'Approved pilot access and trusted installation required' using errcode='42501';end if;
 j:=public.enforce_holistic_session_policy(u,sid,'HAI-STAFF-PILOT');if not coalesce((j->>'allowed')::boolean,false) then raise exception 'Fresh sign-in required' using errcode='42501';end if;
 if p_action='gate_save' then
  if not admin then raise exception 'Administrator required' using errcode='42501'; end if;
  select * into strict p from hls_staff.policy where school_id=p_school;
  if not ((p_data->>'lat')::float8 between -90 and 90 and (p_data->>'lon')::float8 between -180 and 180) then raise exception 'Invalid gate'; end if;
  if not (sqrt(power(((p_data->>'lat')::float8-p.latitude)*111195,2)+power(((p_data->>'lon')::float8-p.longitude)*111195*cos(radians(p.latitude)),2)) between 12 and p.radius_m+60) then raise exception 'Gate too close to centre or too far from campus'; end if;
  insert into hls_staff.school_gate values(p_school,(p_data->>'lat')::float8,(p_data->>'lon')::float8,gen_random_uuid()) on conflict(school_id) do update set lat=excluded.lat,lon=excluded.lon,revision=excluded.revision;
  return '{"saved":true}'::jsonb;
 elsif p_action='gate_setup' then
  if not admin then raise exception 'Administrator required' using errcode='42501'; end if;
  return coalesce((select to_jsonb(g) from hls_staff.school_gate g where school_id=p_school),'{}'::jsonb);
 elsif p_action='gate_history' then
  return (select coalesce(jsonb_agg(to_jsonb(q) order by q.seen_at desc),'[]'::jsonb) from (select e.seen_at,e.direction,coalesce(pr.display_name,'Staff member') display_name from hls_staff.gate_events e join hls_staff.academy_memberships mem on mem.school_id=e.school_id and mem.id=e.member_id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where e.school_id=p_school and (e.member_id=m or mgr) and e.expires_at>t order by e.seen_at desc limit 100) q);
 elsif p_action in ('gate_watch','gate_event') then
  j:=hls_staff.mobile_context(p_school,p_device);
  select * into p from hls_staff.policy where school_id=p_school and enabled and live_presence_enabled and (t at time zone timezone)::time>=work_start and (t at time zone timezone)::time<work_end;
  if not found or not coalesce((j->>'eligible')::boolean,false) or not exists(select from hls_staff.school_gate where school_id=p_school) then return '{"ready":false}'::jsonb; end if;
  j:=j||(select jsonb_build_object('ready',true,'gate_lat',lat,'gate_lon',lon,'revision',revision,'stop_at',least((j->>'ends_at')::timestamptz,(((t at time zone p.timezone)::date+p.work_end) at time zone p.timezone))) from hls_staff.school_gate where school_id=p_school);
  if p_action='gate_watch' then return j; end if;
  if p_data->>'direction' is null or p_data->>'direction' not in ('entry','exit') or p_data->>'shift_id' is distinct from j->>'shift_id' or p_data->>'revision' is distinct from j->>'revision' or p_data->>'notice_version' is distinct from p.notice_version or not coalesce((p_data->>'seen_at')::timestamptz between greatest(t-interval '2 minutes',(j->>'starts_at')::timestamptz) and t+interval '5 seconds',false) then raise exception 'Invalid crossing'; end if;
  insert into hls_staff.gate_events values((p_data->>'id')::uuid,p_school,m,p_device,(j->>'shift_id')::uuid,p_data->>'direction',(p_data->>'seen_at')::timestamptz,t+make_interval(days=>p.retention_days)) on conflict do nothing;
  return '{"saved":true}'::jsonb;
 end if;
 if p_action='home' then
  select * into p from hls_staff.policy where school_id=p_school;
  return jsonb_build_object('roles',ctx->'roles','tracking_enabled',coalesce(p.enabled,false),'live_enabled',coalesce(p.live_presence_enabled,false),'manager',mgr,'administrator',admin,'notice_version',p.notice_version,'inbox',public.academy_staff_gateway_v4(u,p_school,'inbox','{}'::jsonb));
 elsif p_action='board' then
  if not mgr then raise exception 'Access denied' using errcode='42501';end if;
  return hls_staff.campus_live_request(p_school,'board','{}'::jsonb);
 elsif p_action='my_schedule' then return public.academy_staff_gateway_v4(u,p_school,'my_schedule','{}'::jsonb);
 elsif p_action='my_status' then return hls_staff.campus_live_request(p_school,'my_status','{}'::jsonb);
 elsif p_action='campus_config' then return hls_staff.mobile_context(p_school,p_device);
 elsif p_action='publish_presence' then
  return hls_staff.campus_live_request(p_school,'publish',p_data||jsonb_build_object('device_id',p_device,'device_proof',p_proof));
 elsif p_action='pause_presence' then return hls_staff.campus_live_request(p_school,'pause','{}'::jsonb);
 elsif p_action='offline_attendance' then
  if not ((ctx->'roles') ? 'teacher') then raise exception 'Teacher role required' using errcode='42501';end if;
  select * into p from hls_staff.policy where school_id=p_school and enabled;
  if not found or p_data->>'notice_version' is distinct from p.notice_version or p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Current policy acknowledgement required';end if;
  if p_data->>'kind' is null or p_data->>'kind' not in ('arrival','departure','temporary_exit','return') or not exists(select 1 from hls_staff.shifts sh where sh.school_id=p_school and sh.membership_id=m and sh.id=(p_data->>'shift_id')::uuid and (p_data->>'captured_at')::timestamptz>=sh.starts_at and (p_data->>'captured_at')::timestamptz<=sh.ends_at) then raise exception 'Invalid shift or attendance type';end if;
  if p_data ?| array['lat','lon','latitude','longitude','accuracy','accuracy_m'] then raise exception 'Offline records must not include location coordinates';end if;
  if ((p_data->>'captured_at')::timestamptz at time zone p.timezone)::time<p.work_start or ((p_data->>'captured_at')::timestamptz at time zone p.timezone)::time>=p.work_end then raise exception 'Outside approved work hours';end if;
  return public.academy_staff_gateway_v4(u,p_school,'attendance',jsonb_build_object('id',p_data->>'id','shift_id',p_data->>'shift_id','captured_at',p_data->>'captured_at','kind',p_data->>'kind','notice_version',p.notice_version,'source','offline','device_id',p_device,'device_proof',p_proof));
 elsif p_action in ('my_records','request_exit','return_request','lesson_start','lesson_end','qr_redeem') then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action in ('dashboard','review_exit','review_event','review_lesson','correct_event','qr_issue','qr_confirm','staff_roster','schedule_shift','schedule_lesson','report','alerts','relief_candidates','retention_review','config_read') and mgr then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action in ('staff_roster','schedule_shift') and mgr then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='config_read' and admin then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='enable_campus' and admin then
  perform pg_advisory_xact_lock(hashtextextended(p_school::text,1));
  if not exists(select 1 from hls_staff.policy where school_id=p_school and enabled) then
   perform hls_staff.authenticated_request(p_school,'activate_tracking',p_data);
  end if;
  return hls_staff.campus_live_request(p_school,'configure',p_data||jsonb_build_object('enabled',true));
 elsif p_action='pause_campus' and admin then
  return hls_staff.campus_live_request(p_school,'configure',jsonb_build_object('enabled',false));
 elsif p_action='config_draft' and admin then
  return public.academy_staff_gateway_v4(u,p_school,p_action,p_data);
 elsif p_action='pilot_roster' and admin then
  return coalesce((select jsonb_agg(to_jsonb(q) order by q.display_name) from (select distinct mem.id as membership_id,coalesce(pr.display_name,'Staff member') as display_name,exists(select 1 from public.managed_accounts ma join public.user_app_entitlements e on e.school_id=ma.school_id and e.person_id=ma.person_id and e.app_id=app and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) where ma.school_id=p_school and ma.auth_user_id=mem.user_id and ma.status='active') as pilot_approved from hls_staff.academy_memberships mem join hls_staff.academy_roles r on r.school_id=mem.school_id and r.membership_id=mem.id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where mem.school_id=p_school and mem.state='active')q),'[]'::jsonb);
 elsif p_action='approve_pilot_member' and admin then
  target:=(p_data->>'membership_id')::uuid;
  if p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Explicit confirmation required';end if;
  select ma.person_id,case when exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=target and r.role in ('school_admin','principal','headteacher')) then 'admin' else 'teacher' end into target_person,target_role from hls_staff.academy_memberships mem join public.managed_accounts ma on ma.school_id=mem.school_id and ma.auth_user_id=mem.user_id and ma.status='active' and ma.activated_at is not null where mem.id=target and mem.school_id=p_school and mem.state='active' and exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=target) and exists(select 1 from public.user_app_entitlements e join public.app_registry a on a.id=e.app_id join public.school_apps sa on sa.school_id=e.school_id and sa.app_id=e.app_id and sa.status in ('enabled','pilot') where e.school_id=p_school and e.person_id=ma.person_id and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) and a.code in ('HAI-TEACHER','HAI-PRINCIPAL','HAI-ADMINISTRATOR')) limit 1;
  if target_person is null then raise exception 'Existing approved staff account required';end if;
  insert into public.user_app_entitlements(school_id,person_id,app_id,entitlement_role,approval_status,approved_by,approved_at,expires_at,settings) values(p_school,target_person,app,target_role,'approved',u,t,t+interval '30 days','{"pilot_only":true}'::jsonb) on conflict do nothing;
  insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'pilot',target,'pilot_access_requested','Administrator selected existing staff for pilot access');
  return jsonb_build_object('status','check_roster_for_approval');
 elsif p_action='request_assistance' then
  -- Manual assistance request, no location collected or dispatched. Can be used even when monitoring is disabled.
  rid:=(p_data->>'id')::uuid;cat:=p_data->>'category';
  if rid is null or cat is null or cat not in ('medical','security','other') or p_data->'confirm' is distinct from 'true'::jsonb then raise exception 'Explicit request and category required';end if;
  perform pg_advisory_xact_lock(hashtextextended(m::text,25));
  select * into req from hls_staff.assistance_requests where id=rid;
  if found then if req.school_id<>p_school or req.membership_id<>m or req.category<>cat then raise exception 'Conflicting request';end if;return jsonb_build_object('id',rid,'state',req.state);end if;
  select * into req from hls_staff.assistance_requests where school_id=p_school and membership_id=m and state in ('open','acknowledged');
  if found then return jsonb_build_object('id',req.id,'state',req.state);end if;
  insert into hls_staff.assistance_requests(id,school_id,membership_id,category) values(rid,p_school,m,cat);
  insert into hls_staff.notifications(school_id,recipient_membership_id,title,body,notification_kind)
  select p_school,x.id,'Staff assistance requested','A staff member requested assistance. Review the safety inbox immediately. This is not emergency dispatch.','staff_assistance' from hls_staff.academy_memberships x where x.school_id=p_school and x.state='active' and exists(select 1 from hls_staff.academy_roles r where r.school_id=p_school and r.membership_id=x.id and r.role in ('school_admin','principal','headteacher'));
  return jsonb_build_object('id',rid,'state','open');
 elsif p_action='assistance_inbox' then
  return coalesce((select jsonb_agg(to_jsonb(q) order by q.created_at desc) from (select a.id,a.category,a.state,a.created_at,coalesce(pr.display_name,'Staff member') as display_name from hls_staff.assistance_requests a join hls_staff.academy_memberships mem on mem.school_id=a.school_id and mem.id=a.membership_id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where a.school_id=p_school and (mgr or a.membership_id=m) and a.created_at>t-interval '30 days' order by a.created_at desc limit 100)q),'[]'::jsonb);
 elsif p_action in ('acknowledge_assistance','resolve_assistance') and mgr then
  rid:=(p_data->>'id')::uuid;
  if p_action='acknowledge_assistance' then update hls_staff.assistance_requests set state='acknowledged',acknowledged_by=m,acknowledged_at=t where school_id=p_school and id=rid and state='open' returning * into req;
  else update hls_staff.assistance_requests set state='resolved',resolved_by=m,resolved_at=t where school_id=p_school and id=rid and state='acknowledged' returning * into req;end if;
  if not found then raise exception 'Request not eligible';end if;
  insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'assistance',rid,p_action,'Management response recorded');
  insert into hls_staff.notifications(school_id,recipient_membership_id,title,body,notification_kind) values(p_school,req.membership_id,'Assistance request updated','Your assistance request status: '||req.state||'. Contact management directly if still urgent.','staff_assistance_status');
  return jsonb_build_object('id',rid,'state',req.state);
 end if;
 raise exception 'Action not permitted' using errcode='42501';
end $function$
;