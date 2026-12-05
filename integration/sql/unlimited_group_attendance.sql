CREATE OR REPLACE FUNCTION public.hls_two_phone(p_action text, p_class uuid DEFAULT NULL::uuid, p_session uuid DEFAULT NULL::uuid, p_attempt uuid DEFAULT NULL::uuid, p_sdp text DEFAULT NULL::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare u uuid:=auth.uid(); c public.hls_two_phone_calls%rowtype; school uuid; selected uuid; is_host boolean; eligible boolean; ts timestamptz:=clock_timestamp();
begin
 if u is null then raise exception 'Sign in required' using errcode='42501';end if;
 if p_action='discover' then
  return jsonb_build_object('lessons',coalesce((select jsonb_agg(jsonb_build_object('id',s.id,'title',s.title) order by s.starts_at desc)
   from public.hls_two_phone_calls t join public.hls_live_sessions s on s.id=t.session_id
   where s.status='live' and t.host_seen>ts-interval '90 seconds' and
    exists(select 1 from public.hls_live_participants p where p.session_id=s.id and p.user_id=u and p.state<>'removed') and
    exists(select 1 from public.learners l join public.class_learners cl on cl.learner_id=l.id where l.auth_user_id=u and l.school_id=s.school_id and l.status='active' and cl.class_id=s.class_id and cl.status='active')
  ),'[]'::jsonb));
 end if;
 if p_action in ('start','start_group','start_moderated') then
  select c1.school_id into school from public.classes c1 where c1.id=p_class and exists(select 1 from jsonb_array_elements(public.hls_live_my_context()->'classes') j where j->>'id'=p_class::text);
  if school is null then raise exception 'Choose an assigned class' using errcode='42501';end if;
  perform pg_advisory_xact_lock(hashtextextended(p_class::text,7602));
  select * into c from public.hls_two_phone_calls where class_id=p_class for update;
  if found then
   if c.host_seen>ts-interval '90 seconds' and exists(select 1 from public.hls_live_sessions where id=c.session_id and status='live') then
    if c.host_id<>u then raise exception 'Another teacher is hosting';end if;
    if c.seat_limit>1 or p_action in ('start_group','start_moderated') then raise exception 'End the current lesson before starting a group';end if;
    return jsonb_build_object('id',c.session_id);
   end if;
   update public.hls_live_sessions set status='ended',ended_at=ts,updated_at=ts where id=c.session_id and status='live';
   delete from public.hls_two_phone_calls where session_id=c.session_id;
  end if;
  if exists(select 1 from public.hls_live_sessions where class_id=p_class and kind='lesson' and status='live') then raise exception 'This class already has a live lesson';end if;
  selected:=public.hls_live_create(school,'Live lesson · '||(select coalesce(display_name,name) from public.classes where id=p_class),'lesson',p_class);
  perform public.hls_live_manage('start',selected);
  insert into public.hls_two_phone_calls(class_id,session_id,host_id,seat_limit,moderated) values(p_class,selected,u,case when p_action in ('start_group','start_moderated') then greatest(2,(select count(distinct l.id)::int from public.class_learners cl join public.learners l on l.id=cl.learner_id where cl.class_id=p_class and cl.status='active' and l.status='active' and l.school_id=school)) else 1 end,p_action='start_moderated');
  return jsonb_build_object('id',selected);
 end if;
 select * into c from public.hls_two_phone_calls where session_id=p_session for update;
 if not found or c.host_seen<ts-interval '90 seconds' then raise exception 'Lesson ended' using errcode='42501';end if;
 perform public.hls_live_entitlement(p_session);
 is_host:=c.host_id=u;
 if is_host then
  if not exists(select 1 from jsonb_array_elements(public.hls_live_my_context()->'classes') j where j->>'id'=c.class_id::text) then raise exception 'Assignment ended' using errcode='42501';end if;
 elsif not exists(select 1 from public.learners l join public.class_learners cl on cl.learner_id=l.id join public.classes k on k.id=cl.class_id and k.school_id=l.school_id where l.auth_user_id=u and l.status='active' and cl.class_id=c.class_id and cl.status='active') then raise exception 'Class access denied' using errcode='42501';
 end if;
 if p_action='join' and not is_host then
  perform pg_advisory_xact_lock(hashtextextended(u::text,7603));
  if exists(select 1 from public.hls_two_phone_calls t join public.hls_live_sessions s on s.id=t.session_id where t.peer_id=auth.uid() and t.host_seen>now()-interval '90 seconds' and t.peer_seen>now()-interval '35 seconds' and s.status='live' and t.session_id<>p_session) or exists(select 1 from public.hls_small_group_seats g join public.hls_two_phone_calls t on t.session_id=g.session_id join public.hls_live_sessions s on s.id=g.session_id where g.learner_id=u and g.session_id<>p_session and g.seen_at>ts-interval '35 seconds' and t.host_seen>ts-interval '90 seconds' and s.status='live') then raise exception 'Leave your current lesson before joining another class';end if;
 end if;
 if p_action='end' and is_host then
  perform public.hls_live_manage('end',p_session);
  delete from public.hls_two_phone_calls where session_id=p_session;
  return jsonb_build_object('ended',true);
 elsif c.seat_limit>1 then
  delete from public.hls_small_group_seats where session_id=p_session and seen_at<ts-interval '35 seconds';
  if p_action='join' and not is_host and p_attempt is not null then
   insert into public.hls_small_group_seats as existing(session_id,learner_id,attempt,seen_at)
   values(p_session,u,p_attempt,ts)
   on conflict(session_id,learner_id) do update set attempt=excluded.attempt,seen_at=ts,
    offer=case when existing.attempt=excluded.attempt then existing.offer end,
    answer=case when existing.attempt=excluded.attempt then existing.answer end;
  elsif not is_host and not exists(select 1 from public.hls_small_group_seats where session_id=p_session and learner_id=u and attempt=p_attempt) then
   raise exception 'Rejoin this lesson' using errcode='42501';
  elsif p_action='leave' and not is_host then
   delete from public.hls_small_group_seats where session_id=p_session and learner_id=u;
   return jsonb_build_object('left',true);
  elsif p_action in ('offer','answer') then
   if is_host<>(p_action='offer') or p_sdp is null or length(p_sdp) not between 10 and 60000 or left(p_sdp,3)<>'v=0' then raise exception 'Invalid negotiation';end if;
   if is_host then
    update public.hls_small_group_seats set offer=p_sdp where session_id=p_session and attempt=p_attempt and (offer is null or offer=p_sdp);
   else
    update public.hls_small_group_seats set answer=p_sdp where session_id=p_session and learner_id=u and attempt=p_attempt and offer is not null and (answer is null or answer=p_sdp);
   end if;
   if not found then raise exception 'Negotiation expired. Reconnect.';end if;
  elsif p_action<>'poll' then raise exception 'Unsupported group action';
  end if;
  if is_host then
   update public.hls_two_phone_calls set host_seen=ts where session_id=p_session;
   return jsonb_build_object('capacity',null,'seats',coalesce((select jsonb_agg(jsonb_build_object('attempt',g.attempt,'answer',g.answer,'name',coalesce(p.learner_name,'Learner'),'mic_allowed',coalesce(p.mic_allowed,true),'hand_raised_at',p.hand_raised_at) order by p.hand_raised_at nulls last,g.attempt) from public.hls_small_group_seats g left join public.hls_live_participation p on p.session_id=g.session_id and p.user_id=g.learner_id where g.session_id=p_session),'[]'::jsonb));
  end if;
  update public.hls_small_group_seats set seen_at=ts where session_id=p_session and learner_id=u;
  return (select jsonb_build_object('attempt',g.attempt,'offer',g.offer,'answer',g.answer,'mic_allowed',coalesce(p.mic_allowed,not c.moderated),'hand_raised_at',p.hand_raised_at) from public.hls_small_group_seats g left join public.hls_live_participation p on p.session_id=g.session_id and p.user_id=g.learner_id where g.session_id=p_session and g.learner_id=u);
 elsif p_action='join' and not is_host and p_attempt is not null then

  if c.peer_id is not null and c.peer_id<>u and c.peer_seen>ts-interval '35 seconds' then raise exception 'The pilot learner seat is occupied';end if;
  if c.peer_id is distinct from u or c.attempt is distinct from p_attempt then
   update public.hls_two_phone_calls set peer_id=u,peer_seen=ts,attempt=p_attempt,offer=null,answer=null where session_id=p_session;
  end if;
 elsif not is_host and (c.peer_id is distinct from u or c.attempt is distinct from p_attempt) then raise exception 'Rejoin this lesson' using errcode='42501';
 elsif p_action='leave' and not is_host then
  update public.hls_two_phone_calls set peer_id=null,peer_seen=null,attempt=null,offer=null,answer=null where session_id=p_session;
  return jsonb_build_object('left',true);
 elsif p_action in ('offer','answer') then
  if c.attempt is null or p_attempt is distinct from c.attempt or is_host<>(p_action='offer') or p_sdp is null or length(p_sdp) not between 10 and 60000 or left(p_sdp,3)<>'v=0' then raise exception 'Invalid negotiation';end if;
  if is_host then update public.hls_two_phone_calls set offer=p_sdp where session_id=p_session;
  else update public.hls_two_phone_calls set answer=p_sdp where session_id=p_session;end if;
 elsif p_action<>'poll' then raise exception 'Unsupported lesson action';
 end if;
 if is_host then
  update public.hls_two_phone_calls set host_seen=ts where session_id=p_session;
  if c.peer_seen<ts-interval '35 seconds' then update public.hls_two_phone_calls set peer_id=null,peer_seen=null,attempt=null,offer=null,answer=null where session_id=p_session;end if;
 else update public.hls_two_phone_calls set peer_seen=ts where session_id=p_session;end if;
 select * into c from public.hls_two_phone_calls where session_id=p_session;
 return jsonb_build_object('attempt',c.attempt,'offer',c.offer,'answer',c.answer);
end $function$
