create extension if not exists postgis with schema extensions;
create table hls_staff.fences(school_id uuid primary key references public.schools(id), vertices jsonb not null, revision uuid not null, shape extensions.geometry(Polygon,4326) not null);
alter table hls_staff.fences enable row level security;
revoke all on hls_staff.fences from public,anon,authenticated;
create function hls_staff.fence_shape(v jsonb) returns extensions.geometry language plpgsql immutable set search_path=pg_catalog,extensions as $f$
declare pts extensions.geometry[]; ring extensions.geometry; g extensions.geometry;
begin
 if jsonb_typeof(v) is distinct from 'array' or jsonb_array_length(v) not between 3 and 96 then raise exception 'Enter 3 to 96 fence corners'; end if;
 if exists(select from jsonb_array_elements(v) a where jsonb_typeof(a)<>'array' or jsonb_array_length(a)<>2 or jsonb_typeof(a->0)<>'number' or jsonb_typeof(a->1)<>'number' or (a->>0)::float8 not between -89 and 89 or (a->>1)::float8 not between -180 and 180) then raise exception 'Invalid fence corner'; end if;
 select array_agg(st_makepoint((a->>1)::float8,(a->>0)::float8) order by n) into pts from jsonb_array_elements(v) with ordinality t(a,n);
 if (select count(distinct st_asbinary(pt)) from unnest(pts) pt)<>cardinality(pts) then raise exception 'Duplicate fence corner'; end if;
 ring:=st_makeline(pts||array[pts[1]]);g:=st_setsrid(st_makepolygon(ring),4326);
 if not st_isvalid(g) or not st_issimple(ring) or st_area(g::geography)<4 or st_perimeter(g::geography)>50000 then raise exception 'Invalid school perimeter'; end if;
 return g;
end $f$;
create function hls_staff.fence_presence(s uuid,lat float8,lon float8,acc float8,lim float8) returns text language sql stable set search_path=pg_catalog,extensions as $f$
select coalesce((select case when acc>0 and acc<=lim and lat between -90 and 90 and lon between -180 and 180 then case when st_dwithin(st_boundary(shape)::geography,pt::geography,acc) then 'uncertain' when st_contains(shape,pt) then 'inside' else 'outside' end else 'uncertain' end from hls_staff.fences cross join lateral(select st_setsrid(st_makepoint(lon,lat),4326) pt) q where school_id=s),'uncertain')
$f$;
revoke all on function hls_staff.fence_presence(uuid,float8,float8,float8,float8),hls_staff.fence_shape(jsonb) from public,anon,authenticated;
do $guard$ begin if (select pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='hls_staff' and p.proname='pilot_request') is distinct from $old$CREATE OR REPLACE FUNCTION hls_staff.pilot_request(p_school uuid, p_device uuid, p_proof text, p_action text, p_data jsonb)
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
$old$ then raise exception 'Concurrent change'; end if; end $guard$;
CREATE OR REPLACE FUNCTION hls_staff.pilot_request(p_school uuid, p_device uuid, p_proof text, p_action text, p_data jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; u uuid:=auth.uid(); sid uuid; m uuid; app uuid; t timestamptz:=clock_timestamp(); mgr boolean; admin boolean; person uuid; rid uuid; cat text; target uuid; target_person uuid; target_role text; j jsonb; p hls_staff.policy%rowtype; req hls_staff.assistance_requests%rowtype;
begin
 if p_data is null or jsonb_typeof(p_data)<>'object' or octet_length(p_data::text)>(case when p_action='fence_save' then 12000 else 4096 end) then raise exception 'Invalid request';end if;
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 m:=(ctx->>'membership_id')::uuid; sid:=(auth.jwt()->>'session_id')::uuid;
 mgr:=(ctx->'roles') ?| array['school_admin','principal','headteacher'];admin:=(ctx->'roles') ? 'school_admin';
 select ma.person_id,a.id into person,app from public.managed_accounts ma join public.user_app_entitlements e on e.school_id=ma.school_id and e.person_id=ma.person_id and e.approval_status='approved' and (e.expires_at is null or e.expires_at>t) join public.app_registry a on a.id=e.app_id and a.code='HAI-STAFF-PILOT' and a.status='pilot' join public.school_apps sa on sa.school_id=ma.school_id and sa.app_id=a.id and sa.status='pilot' where ma.school_id=p_school and ma.auth_user_id=u and ma.status='active' and ma.activated_at is not null limit 1;
 if app is null or length(coalesce(p_proof,'')) not between 24 and 300 or not exists(select 1 from public.devices d join public.device_app_installations i on i.device_id=d.id and i.app_id=app and i.install_status='active' where d.id=p_device and d.school_id=p_school and d.owner_user_id=u and d.trust_status='trusted' and d.revoked_at is null and d.device_key_hash=encode(sha256(convert_to(p_proof,'UTF8')),'hex')) then raise exception 'Approved pilot access and trusted installation required' using errcode='42501';end if;
 j:=public.enforce_holistic_session_policy(u,sid,'HAI-STAFF-PILOT');if not coalesce((j->>'allowed')::boolean,false) then raise exception 'Fresh sign-in required' using errcode='42501';end if;
 if p_action in ('fence_save','gate_save','gate_event_v2','publish_presence','enable_campus') then perform pg_advisory_xact_lock(hashtextextended(p_school::text,1)); end if;
 if p_action='fence_read' and admin then
  return coalesce((select jsonb_build_object('vertices',vertices,'revision',revision) from hls_staff.fences where school_id=p_school),'{}');
 elsif p_action='fence_save' and admin then
  if (select revision::text from hls_staff.fences where school_id=p_school) is distinct from p_data->>'revision' then raise exception 'Fence changed. Reopen the editor'; end if;
  insert into hls_staff.fences values(p_school,p_data->'vertices',gen_random_uuid(),hls_staff.fence_shape(p_data->'vertices')) on conflict(school_id) do update set vertices=excluded.vertices,revision=excluded.revision,shape=excluded.shape;
  update hls_staff.policy set live_presence_enabled=false where school_id=p_school;
  delete from hls_staff.live_presence where school_id=p_school;
  delete from hls_staff.school_gate where school_id=p_school and not exists(select from hls_staff.fences f where f.school_id=p_school and extensions.st_dwithin(extensions.st_boundary(f.shape)::extensions.geography,extensions.st_setsrid(extensions.st_makepoint(lon,lat),4326)::extensions.geography,8));
  return '{"saved":true}'::jsonb;
 elsif p_action in ('campus_config','gate_watch','gate_event') then return '{"ready":false,"enabled":false,"reason":"polygon_update_required"}'::jsonb;
 elsif p_action='gate_save' then
  if not admin then raise exception 'Administrator required' using errcode='42501'; end if;
  select * into strict p from hls_staff.policy where school_id=p_school;
  if not ((p_data->>'lat')::float8 between -90 and 90 and (p_data->>'lon')::float8 between -180 and 180) then raise exception 'Invalid gate'; end if;
  if not exists(select from hls_staff.fences where school_id=p_school and extensions.st_dwithin(extensions.st_boundary(shape)::extensions.geography,extensions.st_setsrid(extensions.st_makepoint((p_data->>'lon')::float8,(p_data->>'lat')::float8),4326)::extensions.geography,8)) then raise exception 'Gate must be on the surveyed fence'; end if;
  insert into hls_staff.school_gate values(p_school,(p_data->>'lat')::float8,(p_data->>'lon')::float8,gen_random_uuid()) on conflict(school_id) do update set lat=excluded.lat,lon=excluded.lon,revision=excluded.revision;
  return '{"saved":true}'::jsonb;
 elsif p_action='gate_setup' then
  if not admin then raise exception 'Administrator required' using errcode='42501'; end if;
  return coalesce((select to_jsonb(g) from hls_staff.school_gate g where school_id=p_school),'{}'::jsonb);
 elsif p_action='gate_history' then
  return (select coalesce(jsonb_agg(to_jsonb(q) order by q.seen_at desc),'[]'::jsonb) from (select e.seen_at,e.direction,coalesce(pr.display_name,'Staff member') display_name from hls_staff.gate_events e join hls_staff.academy_memberships mem on mem.school_id=e.school_id and mem.id=e.member_id left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id where e.school_id=p_school and (e.member_id=m or mgr) and e.expires_at>t order by e.seen_at desc limit 100) q);
 elsif p_action in ('gate_watch_v2','gate_event_v2') then
  j:=hls_staff.mobile_context(p_school,p_device);
  select * into p from hls_staff.policy where school_id=p_school and enabled and live_presence_enabled and (t at time zone timezone)::time>=work_start and (t at time zone timezone)::time<work_end;
  if not found or not coalesce((j->>'eligible')::boolean,false) or not exists(select from hls_staff.school_gate where school_id=p_school) then return '{"ready":false}'::jsonb; end if;
  j:=j||(select jsonb_build_object('ready',true,'gate_lat',lat,'gate_lon',lon,'revision',revision,'stop_at',least((j->>'ends_at')::timestamptz,(((t at time zone p.timezone)::date+p.work_end) at time zone p.timezone))) from hls_staff.school_gate where school_id=p_school);
  if p_action='gate_watch_v2' then return j; end if;
  if p_data->>'fence_revision' is distinct from j->>'fence_revision' or p_data->>'direction' is null or p_data->>'direction' not in ('entry','exit') or p_data->>'shift_id' is distinct from j->>'shift_id' or p_data->>'revision' is distinct from j->>'revision' or p_data->>'notice_version' is distinct from p.notice_version or not coalesce((p_data->>'seen_at')::timestamptz between greatest(t-interval '2 minutes',(j->>'starts_at')::timestamptz) and t+interval '5 seconds',false) then raise exception 'Invalid crossing'; end if;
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
 elsif p_action='campus_polygon' then return hls_staff.mobile_context(p_school,p_device);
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
  if not exists(select from hls_staff.fences where school_id=p_school) then raise exception 'Save school fence first'; end if;
  perform pg_advisory_xact_lock(hashtextextended(p_school::text,1));
  if not exists(select 1 from hls_staff.policy where school_id=p_school and enabled) then
   perform hls_staff.authenticated_request(p_school,'activate_tracking',p_data);
  end if;
  return hls_staff.campus_live_request(p_school,'configure',p_data||jsonb_build_object('enabled',true));
 elsif p_action='pause_campus' and admin then
  return hls_staff.campus_live_request(p_school,'configure',jsonb_build_object('enabled',false));
 elsif p_action='polygon_draft' and admin then
  select jsonb_build_object('latitude',vertices->0->0,'longitude',vertices->0->1,'radius_m',25) into j from hls_staff.fences where school_id=p_school;
  if j is null then raise exception 'Save school fence first'; end if;
  return public.academy_staff_gateway_v4(u,p_school,'config_draft',p_data||j);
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
do $guard$ begin if (select pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='hls_staff' and p.proname='mobile_context') is distinct from $old$CREATE OR REPLACE FUNCTION hls_staff.mobile_context(p_school uuid, p_device uuid)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; m uuid; cfg hls_staff.policy%rowtype; sh hls_staff.shifts%rowtype; t timestamptz:=clock_timestamp();
begin
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 if not coalesce((ctx->'roles') ? 'teacher',false) then raise exception 'Teacher role required' using errcode='42501'; end if;
 if not coalesce((ctx->>'tracking_enabled')::boolean,false) then return jsonb_build_object('enabled',false,'reason','school_disabled'); end if;
 if p_device is null or not coalesce((ctx->'devices') ? p_device::text,false) then raise exception 'Trusted device required' using errcode='42501'; end if;
 m:=(ctx->>'membership_id')::uuid;
 select * into cfg from hls_staff.policy where school_id=p_school and enabled;
 if not found then return jsonb_build_object('enabled',false,'reason','school_disabled'); end if;
 select * into sh from hls_staff.shifts where school_id=p_school and membership_id=m and starts_at<=t and ends_at>t order by ends_at asc limit 1;
 if not found then return jsonb_build_object('enabled',true,'eligible',false,'reason','no_current_shift'); end if;
 return jsonb_build_object('enabled',true,'eligible',true,'shift_id',sh.id,'starts_at',sh.starts_at,'ends_at',sh.ends_at,'latitude',cfg.latitude,'longitude',cfg.longitude,'radius_m',cfg.radius_m,'max_accuracy_m',cfg.max_accuracy_m,'notice_version',cfg.notice_version,'server_time',t,'config_valid_until',least(sh.ends_at,t+interval '5 minutes'));
end $function$
$old$ then raise exception 'Concurrent change'; end if; end $guard$;
CREATE OR REPLACE FUNCTION hls_staff.mobile_context(p_school uuid, p_device uuid)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; m uuid; cfg hls_staff.policy%rowtype; sh hls_staff.shifts%rowtype; t timestamptz:=clock_timestamp();
begin
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 if not coalesce((ctx->'roles') ? 'teacher',false) then raise exception 'Teacher role required' using errcode='42501'; end if;
 if not coalesce((ctx->>'tracking_enabled')::boolean,false) then return jsonb_build_object('enabled',false,'reason','school_disabled'); end if;
 if p_device is null or not coalesce((ctx->'devices') ? p_device::text,false) then raise exception 'Trusted device required' using errcode='42501'; end if;
 m:=(ctx->>'membership_id')::uuid;
 select * into cfg from hls_staff.policy where school_id=p_school and enabled;
 if not found then return jsonb_build_object('enabled',false,'reason','school_disabled'); end if;
 if not exists(select from hls_staff.fences where school_id=p_school) then return '{"enabled":false,"reason":"fence_required"}'::jsonb; end if;
 select * into sh from hls_staff.shifts where school_id=p_school and membership_id=m and starts_at<=t and ends_at>t order by ends_at asc limit 1;
 if not found then return jsonb_build_object('enabled',true,'eligible',false,'reason','no_current_shift'); end if;
 return jsonb_build_object('enabled',true,'eligible',true,'shift_id',sh.id,'starts_at',sh.starts_at,'ends_at',sh.ends_at,'vertices',(select vertices from hls_staff.fences where school_id=p_school),'fence_revision',(select revision from hls_staff.fences where school_id=p_school),'max_accuracy_m',cfg.max_accuracy_m,'notice_version',cfg.notice_version,'server_time',t,'config_valid_until',least(sh.ends_at,t+interval '5 minutes'));
end $function$
;
do $guard$ begin if (select pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='hls_staff' and p.proname='campus_live_request') is distinct from $old$CREATE OR REPLACE FUNCTION hls_staff.campus_live_request(p_school uuid, p_action text, p_data jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; m uuid; u uuid:=auth.uid(); sid uuid; cfg hls_staff.policy%rowtype; sh hls_staff.shifts%rowtype; t timestamptz; local_t timestamp; until_t timestamptz; dev uuid; captured timestamptz; lat double precision; lon double precision; acc double precision; eligible boolean; yes boolean; out_json jsonb;
begin
 if p_action not in ('configure','publish','pause','my_status','board') or p_action is null or p_data is null or jsonb_typeof(p_data)<>'object' or octet_length(p_data::text)>4096 then raise exception 'Invalid request'; end if;
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 m:=(ctx->>'membership_id')::uuid;
 sid:=(auth.jwt()->>'session_id')::uuid;
 perform pg_advisory_xact_lock(hashtextextended(p_school::text,1));
 t:=clock_timestamp();
 select * into cfg from hls_staff.policy where school_id=p_school;
 if p_action='configure' then
 if not ((ctx->'roles') ? 'school_admin') then raise exception 'Access denied' using errcode='42501'; end if;
 if jsonb_typeof(p_data->'enabled') is distinct from 'boolean' then raise exception 'Explicit setting required'; end if;
 yes:=(p_data->>'enabled')::boolean;
 if yes and (not coalesce(cfg.enabled,false) or p_data->>'notice_version' is distinct from cfg.notice_version or p_data->'campus_boundary_validated' is distinct from 'true'::jsonb or p_data->'staff_notice_includes_live_presence' is distinct from 'true'::jsonb) then raise exception 'Approved campus policy and staff notice required'; end if;
 update hls_staff.policy set live_presence_enabled=yes where school_id=p_school;
 if not found then raise exception 'School policy required'; end if;
 insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'policy',p_school,case when yes then 'live_presence_enabled' else 'live_presence_disabled' end,'Administrator configured campus-only live presence');
 return jsonb_build_object('enabled',yes);
 end if;
 if p_action='board' then
 if not ((ctx->'roles') ?| array['school_admin','principal','headteacher']) then raise exception 'Access denied' using errcode='42501'; end if;
 if not coalesce(cfg.enabled and cfg.live_presence_enabled,false) then return jsonb_build_object('enabled',false,'staff','[]'::jsonb); end if;
 local_t:=t at time zone cfg.timezone;
 if local_t::time<cfg.work_start or local_t::time>=cfg.work_end then return jsonb_build_object('enabled',true,'within_hours',false,'staff','[]'::jsonb); end if;
 select coalesce(jsonb_agg(to_jsonb(q) order by q.display_name,q.membership_id),'[]'::jsonb) into out_json from (
 select mem.id as membership_id,coalesce(pr.display_name,'Staff member') as display_name,
 case when lp.membership_id is not null then 'campus_signal_confirmed' else 'not_currently_verified' end as presence,
 lp.confirmed_at,lp.expires_at,
 l.subject_label as scheduled_subject, l.state as lesson_state,
 case when l.reported_start is not null and l.reported_end is null and l.state='self_reported' then true else false end as lesson_reported_in_progress
 from hls_staff.academy_memberships mem
 join hls_staff.academy_roles role on role.school_id=mem.school_id and role.membership_id=mem.id and role.role='teacher'
 left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id
 left join hls_staff.live_presence lp on lp.school_id=mem.school_id and lp.membership_id=mem.id and lp.expires_at>t and lp.notice_version=cfg.notice_version
 and exists(select 1 from hls_staff.shifts x where x.school_id=lp.school_id and x.id=lp.shift_id and x.membership_id=lp.membership_id and x.starts_at<=t and x.ends_at>t)
 and exists(select 1 from hls_staff.academy_devices d where d.school_id=lp.school_id and d.id=lp.device_id and d.user_id=mem.user_id and d.state='active')
 and exists(select 1 from auth.sessions s where s.id=lp.session_id and s.user_id=mem.user_id and (s.not_after is null or s.not_after>t))
 left join lateral(select ll.subject_label,ll.state,ll.reported_start,ll.reported_end from hls_staff.lessons ll where ll.school_id=mem.school_id and ll.membership_id=mem.id and ll.scheduled_start<=t and ll.scheduled_end>t order by ll.scheduled_start desc limit 1) l on true
 where mem.school_id=p_school and mem.state='active' and exists(select 1 from hls_staff.shifts x where x.school_id=mem.school_id and x.membership_id=mem.id and x.starts_at<=t and x.ends_at>t)
 )q;
 return jsonb_build_object('enabled',true,'within_hours',true,'as_of',t,'staff',out_json);
 end if;
 if not ((ctx->'roles') ? 'teacher') then raise exception 'Teacher role required' using errcode='42501'; end if;
 if p_action='pause' then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','paused');end if;
 if not coalesce(cfg.enabled and cfg.live_presence_enabled,false) then return jsonb_build_object('status','disabled'); end if;
 local_t:=t at time zone cfg.timezone;
 if local_t::time<cfg.work_start or local_t::time>=cfg.work_end then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','outside_work_hours');end if;
 select * into sh from hls_staff.shifts where school_id=p_school and membership_id=m and starts_at<=t and ends_at>t order by ends_at limit 1;
 if not found then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','no_current_shift');end if;
 if p_action='my_status' then
 select jsonb_build_object('status','campus_signal_confirmed','confirmed_at',lp.confirmed_at,'expires_at',lp.expires_at) into out_json from hls_staff.live_presence lp
 where lp.school_id=p_school and lp.membership_id=m and lp.shift_id=sh.id and lp.expires_at>t and lp.notice_version=cfg.notice_version and lp.session_id=sid and exists(select 1 from hls_staff.academy_devices d where d.school_id=p_school and d.id=lp.device_id and d.user_id=u and d.state='active');
 return coalesce(out_json,jsonb_build_object('status','not_currently_verified'));
 end if;
 if p_data->>'notice_version' is distinct from cfg.notice_version or p_data->'monitoring_acknowledged' is distinct from 'true'::jsonb then raise exception 'Current monitoring notice must be acknowledged'; end if;
 dev:=(p_data->>'device_id')::uuid;
 if length(coalesce(p_data->>'device_proof','')) not between 16 and 300 or not exists(select 1 from hls_staff.academy_devices d where d.school_id=p_school and d.id=dev and d.user_id=u and d.state='active' and d.device_key_hash=encode(sha256(convert_to(p_data->>'device_proof','UTF8')),'hex')) then raise exception 'Trusted device proof required' using errcode='42501'; end if;
 captured:=(p_data->>'captured_at')::timestamptz;
 if captured is null or captured<t-interval '60 seconds' or captured>t+interval '10 seconds' then raise exception 'Fresh signal required'; end if;
 lat:=(p_data->>'latitude')::double precision;lon:=(p_data->>'longitude')::double precision;acc:=(p_data->>'accuracy_m')::double precision;
 eligible:=coalesce(lat between -90 and 90 and lon between -180 and 180 and acc>0 and acc<=cfg.max_accuracy_m and p_data->'mock_location'='false'::jsonb and hls_staff.classify_presence(hls_staff.distance_m(cfg.latitude,cfg.longitude,lat,lon),acc,cfg.radius_m,cfg.max_accuracy_m)='inside',false);
 if not eligible then delete from hls_staff.live_presence where school_id=p_school and membership_id=m and device_id=dev;return jsonb_build_object('status','not_currently_verified');end if;
 until_t:=least(t+interval '5 minutes',sh.ends_at,(local_t::date+cfg.work_end) at time zone cfg.timezone);
 if until_t<=t then return jsonb_build_object('status','not_currently_verified');end if;
 if exists(select 1 from hls_staff.live_presence where school_id=p_school and membership_id=m and device_id=dev and session_id=sid and shift_id=sh.id and notice_version=cfg.notice_version and confirmed_at>t-interval '30 seconds' and expires_at>t) then return jsonb_build_object('status','rate_limited');end if;
 insert into hls_staff.live_presence(school_id,membership_id,user_id,device_id,shift_id,session_id,notice_version,confirmed_at,expires_at) values(p_school,m,u,dev,sh.id,sid,cfg.notice_version,t,until_t)
 on conflict(school_id,membership_id) do update set user_id=excluded.user_id,device_id=excluded.device_id,shift_id=excluded.shift_id,session_id=excluded.session_id,notice_version=excluded.notice_version,confirmed_at=excluded.confirmed_at,expires_at=excluded.expires_at;
 return jsonb_build_object('status','campus_signal_confirmed','confirmed_at',t,'expires_at',until_t);
end $function$
$old$ then raise exception 'Concurrent change'; end if; end $guard$;
CREATE OR REPLACE FUNCTION hls_staff.campus_live_request(p_school uuid, p_action text, p_data jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
declare ctx jsonb; m uuid; u uuid:=auth.uid(); sid uuid; cfg hls_staff.policy%rowtype; sh hls_staff.shifts%rowtype; t timestamptz; local_t timestamp; until_t timestamptz; dev uuid; captured timestamptz; lat double precision; lon double precision; acc double precision; eligible boolean; yes boolean; out_json jsonb;
begin
 if p_action not in ('configure','publish','pause','my_status','board') or p_action is null or p_data is null or jsonb_typeof(p_data)<>'object' or octet_length(p_data::text)>4096 then raise exception 'Invalid request'; end if;
 ctx:=hls_staff.authenticated_request(p_school,'my_context','{}'::jsonb);
 m:=(ctx->>'membership_id')::uuid;
 sid:=(auth.jwt()->>'session_id')::uuid;
 perform pg_advisory_xact_lock(hashtextextended(p_school::text,1));
 t:=clock_timestamp();
 select * into cfg from hls_staff.policy where school_id=p_school;
 if p_action='configure' then
 if not ((ctx->'roles') ? 'school_admin') then raise exception 'Access denied' using errcode='42501'; end if;
 if jsonb_typeof(p_data->'enabled') is distinct from 'boolean' then raise exception 'Explicit setting required'; end if;
 yes:=(p_data->>'enabled')::boolean;
 if yes and (not coalesce(cfg.enabled,false) or p_data->>'notice_version' is distinct from cfg.notice_version or p_data->'campus_boundary_validated' is distinct from 'true'::jsonb or p_data->'staff_notice_includes_live_presence' is distinct from 'true'::jsonb) then raise exception 'Approved campus policy and staff notice required'; end if;
 update hls_staff.policy set live_presence_enabled=yes where school_id=p_school;
 if not found then raise exception 'School policy required'; end if;
 insert into hls_staff.audit(school_id,actor_membership_id,record_kind,record_id,action,reason) values(p_school,m,'policy',p_school,case when yes then 'live_presence_enabled' else 'live_presence_disabled' end,'Administrator configured campus-only live presence');
 return jsonb_build_object('enabled',yes);
 end if;
 if p_action='board' then
 if not ((ctx->'roles') ?| array['school_admin','principal','headteacher']) then raise exception 'Access denied' using errcode='42501'; end if;
 if not coalesce(cfg.enabled and cfg.live_presence_enabled,false) then return jsonb_build_object('enabled',false,'staff','[]'::jsonb); end if;
 local_t:=t at time zone cfg.timezone;
 if local_t::time<cfg.work_start or local_t::time>=cfg.work_end then return jsonb_build_object('enabled',true,'within_hours',false,'staff','[]'::jsonb); end if;
 select coalesce(jsonb_agg(to_jsonb(q) order by q.display_name,q.membership_id),'[]'::jsonb) into out_json from (
 select mem.id as membership_id,coalesce(pr.display_name,'Staff member') as display_name,
 case when lp.membership_id is not null then 'campus_signal_confirmed' else 'not_currently_verified' end as presence,
 lp.confirmed_at,lp.expires_at,
 l.subject_label as scheduled_subject, l.state as lesson_state,
 case when l.reported_start is not null and l.reported_end is null and l.state='self_reported' then true else false end as lesson_reported_in_progress
 from hls_staff.academy_memberships mem
 join hls_staff.academy_roles role on role.school_id=mem.school_id and role.membership_id=mem.id and role.role='teacher'
 left join hls_staff.academy_profiles pr on pr.school_id=mem.school_id and pr.user_id=mem.user_id
 left join hls_staff.live_presence lp on lp.school_id=mem.school_id and lp.membership_id=mem.id and lp.expires_at>t and lp.notice_version=cfg.notice_version
 and exists(select 1 from hls_staff.shifts x where x.school_id=lp.school_id and x.id=lp.shift_id and x.membership_id=lp.membership_id and x.starts_at<=t and x.ends_at>t)
 and exists(select 1 from hls_staff.academy_devices d where d.school_id=lp.school_id and d.id=lp.device_id and d.user_id=mem.user_id and d.state='active')
 and exists(select 1 from auth.sessions s where s.id=lp.session_id and s.user_id=mem.user_id and (s.not_after is null or s.not_after>t))
 left join lateral(select ll.subject_label,ll.state,ll.reported_start,ll.reported_end from hls_staff.lessons ll where ll.school_id=mem.school_id and ll.membership_id=mem.id and ll.scheduled_start<=t and ll.scheduled_end>t order by ll.scheduled_start desc limit 1) l on true
 where mem.school_id=p_school and mem.state='active' and exists(select 1 from hls_staff.shifts x where x.school_id=mem.school_id and x.membership_id=mem.id and x.starts_at<=t and x.ends_at>t)
 )q;
 return jsonb_build_object('enabled',true,'within_hours',true,'as_of',t,'staff',out_json);
 end if;
 if not ((ctx->'roles') ? 'teacher') then raise exception 'Teacher role required' using errcode='42501'; end if;
 if p_action='pause' then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','paused');end if;
 if not coalesce(cfg.enabled and cfg.live_presence_enabled,false) then return jsonb_build_object('status','disabled'); end if;
 local_t:=t at time zone cfg.timezone;
 if local_t::time<cfg.work_start or local_t::time>=cfg.work_end then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','outside_work_hours');end if;
 select * into sh from hls_staff.shifts where school_id=p_school and membership_id=m and starts_at<=t and ends_at>t order by ends_at limit 1;
 if not found then delete from hls_staff.live_presence where school_id=p_school and membership_id=m;return jsonb_build_object('status','no_current_shift');end if;
 if p_action='my_status' then
 select jsonb_build_object('status','campus_signal_confirmed','confirmed_at',lp.confirmed_at,'expires_at',lp.expires_at) into out_json from hls_staff.live_presence lp
 where lp.school_id=p_school and lp.membership_id=m and lp.shift_id=sh.id and lp.expires_at>t and lp.notice_version=cfg.notice_version and lp.session_id=sid and exists(select 1 from hls_staff.academy_devices d where d.school_id=p_school and d.id=lp.device_id and d.user_id=u and d.state='active');
 return coalesce(out_json,jsonb_build_object('status','not_currently_verified'));
 end if;
 if p_data->>'notice_version' is distinct from cfg.notice_version or p_data->'monitoring_acknowledged' is distinct from 'true'::jsonb then raise exception 'Current monitoring notice must be acknowledged'; end if;
 dev:=(p_data->>'device_id')::uuid;
 if length(coalesce(p_data->>'device_proof','')) not between 16 and 300 or not exists(select 1 from hls_staff.academy_devices d where d.school_id=p_school and d.id=dev and d.user_id=u and d.state='active' and d.device_key_hash=encode(sha256(convert_to(p_data->>'device_proof','UTF8')),'hex')) then raise exception 'Trusted device proof required' using errcode='42501'; end if;
 captured:=(p_data->>'captured_at')::timestamptz;
 if captured is null or captured<t-interval '60 seconds' or captured>t+interval '10 seconds' then raise exception 'Fresh signal required'; end if;
 lat:=(p_data->>'latitude')::double precision;lon:=(p_data->>'longitude')::double precision;acc:=(p_data->>'accuracy_m')::double precision;
 eligible:=coalesce(lat between -90 and 90 and lon between -180 and 180 and acc>0 and acc<=cfg.max_accuracy_m and p_data->'mock_location'='false'::jsonb and hls_staff.fence_presence(p_school,lat,lon,acc,cfg.max_accuracy_m)='inside',false);
 if not eligible then delete from hls_staff.live_presence where school_id=p_school and membership_id=m and device_id=dev;return jsonb_build_object('status','not_currently_verified');end if;
 until_t:=least(t+interval '5 minutes',sh.ends_at,(local_t::date+cfg.work_end) at time zone cfg.timezone);
 if until_t<=t then return jsonb_build_object('status','not_currently_verified');end if;
 if exists(select 1 from hls_staff.live_presence where school_id=p_school and membership_id=m and device_id=dev and session_id=sid and shift_id=sh.id and notice_version=cfg.notice_version and confirmed_at>t-interval '30 seconds' and expires_at>t) then return jsonb_build_object('status','rate_limited');end if;
 insert into hls_staff.live_presence(school_id,membership_id,user_id,device_id,shift_id,session_id,notice_version,confirmed_at,expires_at) values(p_school,m,u,dev,sh.id,sid,cfg.notice_version,t,until_t)
 on conflict(school_id,membership_id) do update set user_id=excluded.user_id,device_id=excluded.device_id,shift_id=excluded.shift_id,session_id=excluded.session_id,notice_version=excluded.notice_version,confirmed_at=excluded.confirmed_at,expires_at=excluded.expires_at;
 return jsonb_build_object('status','campus_signal_confirmed','confirmed_at',t,'expires_at',until_t);
end $function$
;
do $guard$ begin if (select pg_get_functiondef(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='hls_staff' and p.proname='record_event') is distinct from $old$CREATE OR REPLACE FUNCTION hls_staff.record_event(p_id uuid, p_school uuid, p_user uuid, p_device uuid, p_shift uuid, p_kind text, p_captured timestamp with time zone, p_lat double precision, p_lon double precision, p_accuracy double precision, p_source text)
 RETURNS uuid
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog'
AS $function$
declare p hls_staff.policy%rowtype; e text; old hls_staff.events%rowtype;
begin
 select * into old from hls_staff.events where id=p_id;
 if found then
  if old.school_id=p_school and old.user_id=p_user and old.device_id=p_device and old.shift_id=p_shift and old.kind=p_kind and old.captured_at=p_captured and old.source=p_source then return old.id; end if;
  raise exception 'Conflicting event identifier';
 end if;
 select * into p from hls_staff.policy where school_id=p_school and enabled;
 if not found then raise exception 'Staff tracking is not enabled'; end if;
 if p_source not in ('online','offline') then raise exception 'Invalid event source'; end if;
 if p_lat is null or p_lon is null or p_lat not between -90 and 90 or p_lon not between -180 and 180 then e='uncertain';
 else e=hls_staff.classify_presence(hls_staff.distance_m(p.latitude,p.longitude,p_lat,p_lon),p_accuracy,p.radius_m,p.max_accuracy_m); end if;
 insert into hls_staff.events(id,school_id,user_id,device_id,shift_id,kind,captured_at,evidence,source) values(p_id,p_school,p_user,p_device,p_shift,p_kind,p_captured,e,p_source);
 return p_id;
end $function$
$old$ then raise exception 'Concurrent change'; end if; end $guard$;
CREATE OR REPLACE FUNCTION hls_staff.record_event(p_id uuid, p_school uuid, p_user uuid, p_device uuid, p_shift uuid, p_kind text, p_captured timestamp with time zone, p_lat double precision, p_lon double precision, p_accuracy double precision, p_source text)
 RETURNS uuid
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog'
AS $function$
declare p hls_staff.policy%rowtype; e text; old hls_staff.events%rowtype;
begin
 select * into old from hls_staff.events where id=p_id;
 if found then
  if old.school_id=p_school and old.user_id=p_user and old.device_id=p_device and old.shift_id=p_shift and old.kind=p_kind and old.captured_at=p_captured and old.source=p_source then return old.id; end if;
  raise exception 'Conflicting event identifier';
 end if;
 select * into p from hls_staff.policy where school_id=p_school and enabled;
 if not found then raise exception 'Staff tracking is not enabled'; end if;
 if p_source not in ('online','offline') then raise exception 'Invalid event source'; end if;
 if p_lat is null or p_lon is null or p_lat not between -90 and 90 or p_lon not between -180 and 180 then e='uncertain';
 else e=hls_staff.fence_presence(p_school,p_lat,p_lon,p_accuracy,p.max_accuracy_m); end if;
 insert into hls_staff.events(id,school_id,user_id,device_id,shift_id,kind,captured_at,evidence,source) values(p_id,p_school,p_user,p_device,p_shift,p_kind,p_captured,e,p_source);
 return p_id;
end $function$
;
