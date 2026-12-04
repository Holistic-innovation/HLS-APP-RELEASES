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
 override fun onActivityCreated(a:Activity,state:Bundle?){
  if(!a.javaClass.name.startsWith("hls.classroom."))return
  a.window.decorView.post {
   if(a.isDestroyed)return@post
   val root=a.findViewById<FrameLayout>(android.R.id.content) ?: return@post
   val web=findWeb(root) ?: return@post
   val bar=Button(a).apply{
    text="Smart Staff";isAllCaps=false;setTextColor(android.graphics.Color.WHITE);setBackgroundColor(0xff104c52.toInt())
    setOnClickListener {
     if(web.url?.substringBefore('?')!="file:///android_asset/www/index.html"){Toast.makeText(a,"Open your role dashboard first.",Toast.LENGTH_SHORT).show();return@setOnClickListener}
     web.evaluateJavascript("JSON.stringify(window.hlsStaffHostIdentity?.() || null)"){encoded->
      if(a.isFinishing||a.isDestroyed)return@evaluateJavascript
      val identity=runCatching{JSONObject(JSONTokener(encoded).nextValue() as String)}.getOrNull()
      if(identity==null){Toast.makeText(a,"Sign in to your role app first.",Toast.LENGTH_SHORT).show();return@evaluateJavascript}
      a.startActivity(Intent(a,CampusActivity::class.java).putExtra("login_id",identity.getString("login")).putExtra("account_id",identity.getString("account")).putExtra("school_id",identity.getString("school")))
     }
    }
   }
   val height=(48*a.resources.displayMetrics.density+0.5f).toInt()
   val host=root.getChildAt(0) ?: return@post
   val params=host.layoutParams as? FrameLayout.LayoutParams ?: return@post
   params.topMargin+=height;host.layoutParams=params
   root.addView(bar,FrameLayout.LayoutParams(-1,height,Gravity.TOP))
  }
 }
 private fun findWeb(view:View):WebView?{
  if(view is WebView)return view
  if(view is ViewGroup)for(i in 0 until view.childCount)findWeb(view.getChildAt(i))?.let{return it}
  return null
 }
 override fun onActivityStarted(a:Activity){}
 override fun onActivityResumed(a:Activity){}
 override fun onActivityPaused(a:Activity){}
 override fun onActivityStopped(a:Activity){}
 override fun onActivitySaveInstanceState(a:Activity,b:Bundle){}
 override fun onActivityDestroyed(a:Activity){}
}
