package com.holistic.staff.pilot

import android.app.*
import android.os.Bundle
import android.content.Intent
import android.view.*
import android.webkit.WebView
import android.widget.*
import org.json.JSONObject
import org.json.JSONTokener

class RoleApplication : Application(), Application.ActivityLifecycleCallbacks {
 override fun onCreate(){super.onCreate();registerActivityLifecycleCallbacks(this)}
 private val handler=android.os.Handler(android.os.Looper.getMainLooper())
 private var watch:Runnable?=null
 override fun onActivityCreated(a:Activity,state:Bundle?){}
 override fun onActivityResumed(a:Activity){
  if(!a.javaClass.name.startsWith("hls.classroom."))return
  val root=a.window.decorView
  val check=object:Runnable{
   var web:WebView?=null
   var claimed=false
   override fun run(){
    if(watch!==this || a.isFinishing || a.isDestroyed)return
    if(web?.isAttachedToWindow!=true)web=findWeb(root)
    val v=web
    val uri=v?.url?.let{android.net.Uri.parse(it)}
    val requested=uri?.scheme=="file" && uri.authority.isNullOrEmpty() && uri.path=="/android_asset/www/index.html" && uri.fragment=="open-smart-staff"
    if(!requested)claimed=false
    if(requested && !claimed && v!=null){
     claimed=true
     v.evaluateJavascript("(function(){location.hash='';return JSON.stringify(window.hlsStaffHostIdentity?.() || null)})()"){encoded->
      if(watch!==this || a.isDestroyed || a.isFinishing)return@evaluateJavascript
      val id=runCatching{JSONObject(JSONTokener(encoded).nextValue() as String)}.getOrNull()
      if(id==null){Toast.makeText(a,"Sign in to your role dashboard first.",Toast.LENGTH_SHORT).show();return@evaluateJavascript}
      a.startActivity(Intent(a,CampusActivity::class.java).putExtra("login_id",id.getString("login")).putExtra("account_id",id.getString("account")).putExtra("school_id",id.getString("school")))
     }
    }
    handler.postDelayed(this,350)
   }
  }
  watch?.let{handler.removeCallbacks(it)};watch=check;handler.post(check)
 }
 override fun onActivityPaused(a:Activity){if(a.javaClass.name.startsWith("hls.classroom.")){watch?.let{handler.removeCallbacks(it)};watch=null}}
 private fun findWeb(view:View):WebView?{
  if(view is WebView)return view
  if(view is ViewGroup)for(i in 0 until view.childCount)findWeb(view.getChildAt(i))?.let{return it}
  return null
 }
 override fun onActivityStarted(a:Activity){}
 override fun onActivityStopped(a:Activity){}
 override fun onActivitySaveInstanceState(a:Activity,b:Bundle){}
 override fun onActivityDestroyed(a:Activity){}
}
