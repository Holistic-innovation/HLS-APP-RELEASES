package com.holistic.staff.pilot
import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.gms.location.*
import java.util.UUID

object PilotFence {
 private const val KEY="pilot_fence"
 fun prefs(c:Context)=c.getSharedPreferences(KEY,Context.MODE_PRIVATE)
 private fun intent(c:Context,id:String)=Intent(c,FenceReceiver::class.java).setAction(c.packageName+".TEST_FENCE").setData(Uri.parse("hls-pilot://fence/"+id))
 private fun pi(c:Context,id:String)=PendingIntent.getBroadcast(c,0,intent(c,id),PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31) PendingIntent.FLAG_MUTABLE else 0))
 fun status(c:Context):String {
  val p=prefs(c);if(p.getString("id",null)==null)return "Boundary test inactive"
  val now=SystemClock.elapsedRealtime()
  val boot=if(Build.VERSION.SDK_INT>=24)android.provider.Settings.Global.getInt(c.contentResolver,android.provider.Settings.Global.BOOT_COUNT,-1) else -1
  val remaining=p.getLong("expires",0)-now
  if(remaining<=0||boot!=p.getInt("boot",-2)){stop(c);return "Boundary test expired"}
  if(!p.getBoolean("registered",false))return "Registering boundary…"
  val last=p.getString("last_event","Awaiting boundary signal")
  return "Active · "+((remaining+999)/1000/60)+"m "+((remaining+999)/1000%60)+"s remaining\n"+last
 }
 fun stop(c:Context){val id=prefs(c).getString("id",null);prefs(c).edit().clear().commit();NotificationManagerCompat.from(c).cancel(17001);if(id!=null){runCatching{LocationServices.getGeofencingClient(c).removeGeofences(listOf(id))};pi(c,id).cancel()}}
 @android.annotation.SuppressLint("MissingPermission")
 fun arm(c:Context,lat:Double,lon:Double,result:(String)->Unit){
  stop(c);val id=UUID.randomUUID().toString();val elapsed=SystemClock.elapsedRealtime()
  val boot=if(Build.VERSION.SDK_INT>=24)android.provider.Settings.Global.getInt(c.contentResolver,android.provider.Settings.Global.BOOT_COUNT,-1) else -1
  if(!prefs(c).edit().putString("id",id).putLong("expires",elapsed+900000).putInt("boot",boot).commit()){result("Could not save local registration.");return}
  val f=Geofence.Builder().setRequestId(id).setCircularRegion(lat,lon,150f).setExpirationDuration(900000).setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT).setNotificationResponsiveness(120000).build()
  val req=GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).addGeofence(f).build()
  try{LocationServices.getGeofencingClient(c).addGeofences(req,pi(c,id)).addOnSuccessListener{
   if(prefs(c).getString("id",null)==id){prefs(c).edit().putBoolean("registered",true).apply();result("Armed: 150 m local boundary, 15 minutes. Minimise app to test notification. No server upload.")} else {LocationServices.getGeofencingClient(c).removeGeofences(listOf(id));pi(c,id).cancel()}
  }.addOnFailureListener{if(prefs(c).getString("id",null)==id)stop(c);result("Geofence unavailable; check permissions and Play Services.")}}catch(_:Exception){stop(c);result("Geofence unavailable.")}
 }
}
class FenceReceiver:BroadcastReceiver(){
 @android.annotation.SuppressLint("MissingPermission")
 override fun onReceive(c:Context,i:Intent){
  if(i.action!=c.packageName+".TEST_FENCE")return
  val p=PilotFence.prefs(c);val id=p.getString("id",null)?:return
  if(i.data?.lastPathSegment!=id)return
  val boot=if(Build.VERSION.SDK_INT>=24)android.provider.Settings.Global.getInt(c.contentResolver,android.provider.Settings.Global.BOOT_COUNT,-1) else -1
  val now=SystemClock.elapsedRealtime()
  if(boot!=p.getInt("boot",-2)||now>=p.getLong("expires",0)){PilotFence.stop(c);return}
  val e=GeofencingEvent.fromIntent(i)?:return
  if(e.hasError()||e.triggeringGeofences?.none{it.requestId==id}!=false)return
  val msg=when(e.geofenceTransition){Geofence.GEOFENCE_TRANSITION_ENTER->"Test boundary entered";Geofence.GEOFENCE_TRANSITION_EXIT->"Test boundary exited";else->return}
  val previous=p.getString("last_event",null)
  if(previous==msg && now-p.getLong("last",-120000)<120000)return
  p.edit().putLong("last",now).putString("last_event",msg).apply()
  if(Build.VERSION.SDK_INT>=26)c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("pilot","Local boundary tests",NotificationManager.IMPORTANCE_DEFAULT))
  val launch=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  if(NotificationManagerCompat.from(c).areNotificationsEnabled())runCatching{NotificationManagerCompat.from(c).notify(17001,NotificationCompat.Builder(c,"pilot").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(msg).setContentText("Hardware pilot only. No attendance recorded.").setContentIntent(launch).setAutoCancel(true).build())}
 }
}
