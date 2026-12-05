package com.holistic.staff.pilot
import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.location.Location
import android.os.*
import com.google.android.gms.location.*
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.*
internal class ApiError(val code:String):Exception()
internal object StaffNetwork {
 private val base="https://dwjufhcxaksseffgtsrq.supabase.co"
 // Public client key only; never an administrator or service-role key.
 private val anon="eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImR3anVmaGN4YWtzc2VmZmd0c3JxIiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODcyMjE0MTAsImV4cCI6MjEwMjc5NzQxMH0.YWtO8fI6s0kV_yUBC6aoIcI-KQeCMm0s1okUlJiPTPE"
 fun post(path:String,body:JSONObject,bearer:String):Any{
  val c=(URL(base+path).openConnection() as HttpsURLConnection)
  try{
   c.requestMethod="POST";c.connectTimeout=12000;c.readTimeout=15000;c.instanceFollowRedirects=false;c.doOutput=true
   c.setRequestProperty("apikey",anon);c.setRequestProperty("Authorization","Bearer "+bearer.ifEmpty{anon});c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Accept","application/json")
   c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
   val status=c.responseCode;val stream=if(status in 200..299)c.inputStream else c.errorStream
   val raw=stream?.bufferedReader()?.use{it.readText()}?:""
   val value=runCatching{org.json.JSONTokener(raw).nextValue()}.getOrNull()
   if(status !in 200..299){val x=value as? JSONObject;throw ApiError(x?.optString("error")?.takeIf{it.isNotBlank()}?:x?.optString("code")?:"http")}
   return value?:JSONObject()
  }finally{c.disconnect()}
 }

}

// Only the service's private process memory contains the current session.
internal data class GateAuth(val token:String,val school:String,val device:String,val proof:String){
 fun call(action:String,data:JSONObject=JSONObject())=StaffNetwork.post("/rest/v1/rpc/academy_staff_pilot_request",
  JSONObject().put("p_school",school).put("p_device",device).put("p_proof",proof).put("p_action",action).put("p_data",data),token) as JSONObject
}
class GateService:Service(){
 companion object { internal var session:GateAuth?=null; internal var initial:JSONObject?=null }
 private val handler=Handler(Looper.getMainLooper())
 private val worker=Executors.newSingleThreadExecutor()
 private var auth:GateAuth?=null
 private var config=JSONObject()
 private var running=false
 private var previous:Location?=null
 private var stopAt=0L
 private var validUntil=0L
 private var serverOffset=0L
 private val fused by lazy{LocationServices.getFusedLocationProviderClient(this)}
 private val cb=object:LocationCallback(){override fun onLocationResult(result:LocationResult){result.locations.forEach{sample(it)}}}
 override fun onBind(intent:Intent?)=null
 private fun stopWatch(){running=false;previous=null;fused.removeLocationUpdates(cb);stopSelf()}
 private fun configure(c:JSONObject){
  val now=SystemClock.elapsedRealtime()
  serverOffset=Instant.parse(c.getString("server_time")).toEpochMilli()-now
  stopAt=Instant.parse(c.getString("stop_at")).toEpochMilli()-serverOffset
  validUntil=minOf(stopAt,now+65000)
  config=c
 }
 private val tick=object:Runnable{override fun run(){
  if(!running)return
  if(SystemClock.elapsedRealtime()>=validUntil){stopWatch();return}
  handler.postDelayed(this,1000)
 }}
 private val refresh=object:Runnable{override fun run(){
  val a=auth?:return
  worker.execute{val c=runCatching{a.call("gate_watch")}.getOrNull()
   handler.post{if(running){if(c==null||!c.optBoolean("ready")||listOf("shift_id","revision","notice_version").any{c.optString(it)!=config.optString(it)})stopWatch()
   else {configure(c);handler.postDelayed(this,25000)}}}
  }
 }}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  if(intent?.action=="STOP"){stopWatch();return START_NOT_STICKY}
  if(running)return START_NOT_STICKY
  val nm=getSystemService(NotificationManager::class.java)
  nm.createNotificationChannel(NotificationChannel("shift_gate","School gate recording",NotificationManager.IMPORTANCE_LOW))
  val stop=PendingIntent.getService(this,2,Intent(this,GateService::class.java).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  val note=Notification.Builder(this,"shift_gate").setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("School gate recording active").setContentText("Detecting entries and exits during your shift").setOngoing(true).addAction(Notification.Action.Builder(null,"Stop",stop).build()).build()
  startForeground(7104,note)
  auth=session;val c=initial
  if(auth==null||c==null||checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){stopWatch();return START_NOT_STICKY}
  configure(c);running=true
  val req=LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY,3000).setMinUpdateIntervalMillis(1500).build()
  fused.requestLocationUpdates(req,cb,Looper.getMainLooper()).addOnFailureListener{stopWatch()}
  handler.post(tick);handler.postDelayed(refresh,25000)
  return START_NOT_STICKY
 }
 private fun sample(l:Location){
  if(!running || SystemClock.elapsedRealtime()>=validUntil)return
  if(l.isFromMockProvider||!l.hasAccuracy()||l.accuracy !in 0f..minOf(12f,config.getDouble("max_accuracy_m").toFloat())||(SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos) !in 0L..10000000000L)return
  val gateLat=config.getDouble("gate_lat");val gateLon=config.getDouble("gate_lon")
  val k=111195.0*cos(Math.toRadians(gateLat))
  val cx=(config.getDouble("longitude")-gateLon)*k;val cy=(config.getDouble("latitude")-gateLat)*111195
  val norm=hypot(cx,cy);if(norm<10)return
  fun along(p:Location)=((p.longitude-gateLon)*k*cx+(p.latitude-gateLat)*111195*cy)/norm
  fun across(p:Location)=((p.longitude-gateLon)*k*cy-(p.latitude-gateLat)*111195*cx)/norm
  val y=along(l);if(abs(y)<maxOf(4.0,l.accuracy.toDouble()))return
  val old=previous;previous=l;if(old==null)return
  val x=along(old);val dt=(l.elapsedRealtimeNanos-old.elapsedRealtimeNanos)/1e9
  if(x*y>=0 || dt !in 1.0..35.0 || old.distanceTo(l)>50 || old.distanceTo(l)/dt>4.0)return
  val frac=-x/(y-x)
  if(abs(across(old)+(across(l)-across(old))*frac)>8.0)return
  val seen=serverOffset+((old.elapsedRealtimeNanos+(l.elapsedRealtimeNanos-old.elapsedRealtimeNanos)*frac)/1e6).toLong()
  val event=JSONObject().put("id",UUID.randomUUID().toString()).put("direction",if(y>0)"entry" else "exit").put("seen_at",Instant.ofEpochMilli(seen).toString())
  for(key in listOf("shift_id","revision","notice_version"))event.put(key,config.getString(key))
  val a=auth?:return
  worker.execute{val saved=runCatching{a.call("gate_event",event)}.recoverCatching{a.call("gate_event",event)}.getOrNull()?.optBoolean("saved")==true
   if(!saved)handler.post{if(running){android.widget.Toast.makeText(this,"Crossing could not be saved. Recording stopped.",android.widget.Toast.LENGTH_LONG).show();stopWatch()}}}
 }
 override fun onDestroy(){running=false;handler.removeCallbacksAndMessages(null);fused.removeLocationUpdates(cb);worker.shutdown();session=null;initial=null;auth=null;stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
}
