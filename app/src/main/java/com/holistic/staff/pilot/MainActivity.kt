package com.holistic.staff.pilot

import android.Manifest
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import android.widget.*
import androidx.fragment.app.FragmentActivity
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.util.UUID

class MainActivity : FragmentActivity() {
 private lateinit var status: TextView
 private lateinit var body: LinearLayout
 private val handler=Handler(Looper.getMainLooper())
 private var qr:Dialog?=null
 private var locationRequest:CancellationTokenSource?=null
 private var generation=0
 private val permission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){message("Permission result received. Review settings, then select the test again.")}
 private val scanner=registerForActivityResult(ScanContract()){r->
  val p=r.contents?.split(":")
  val valid=p!=null && p.size==4 && p[0]=="HLSSTAFFPILOT" && p[1]=="1" && runCatching { UUID.fromString(p[2]); val expiry=p[3].toLong(); expiry>System.currentTimeMillis() && expiry-System.currentTimeMillis()<=90000 }.getOrDefault(false)
  message(if(valid) "Valid pilot QR format and local expiry. Not a verified attendance record." else "Scan cancelled, expired or invalid. Production HLS QR codes are intentionally not accepted.")
 }
 private fun message(s:String){status.text=s}
 private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
 private fun add(title:String,run:()->Unit){body.addView(Button(this).apply{text=title;isAllCaps=false;setOnClickListener{run()}})}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  val scroll=ScrollView(this);body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(48),dp(24),dp(24));setBackgroundColor(Color.rgb(245,248,252))}
  scroll.addView(body);setContentView(scroll)
  body.addView(TextView(this).apply{text="HOLISTIC LEARNING SYSTEM";textSize=14f;setTextColor(Color.rgb(31,79,125))})
  body.addView(TextView(this).apply{text="Smart Staff · Android pilot";textSize=28f;setTextColor(Color.rgb(18,51,91))})
  body.addView(TextView(this).apply{text="Hardware testing only. No login, employee tracking, attendance submission or server connection. GPS is used only for a voluntary 15-minute local boundary test.";textSize=16f;setPadding(0,dp(12),0,dp(16))})
  status=TextView(this).apply{text="Choose a test";textSize=16f;setPadding(dp(12),dp(12),dp(12),dp(12));setBackgroundColor(Color.WHITE)};body.addView(status)
  add("1 · Test biometric authentication"){biometric()}
  add("2 · Display temporary test QR"){displayQr()}
  add("3 · Scan test QR"){scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan pilot QR on another phone").setBeepEnabled(false).setBarcodeImageEnabled(false))}
  add("4 · Allow precise location"){permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))}
  add("5 · Review background location permission"){if(Build.VERSION.SDK_INT==29)permission.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) else if(Build.VERSION.SDK_INT>=30)startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName))) else message("Background permission not separate on this Android version.")}
  add("6 · Allow test reminders"){if(Build.VERSION.SDK_INT>=33)permission.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) else message("Check app notification settings.")}
  add("7 · Arm 15-minute test around current location"){arm()}
  add("Stop boundary test"){generation++;locationRequest?.cancel();PilotFence.stop(this);message("Local boundary test stopped.")}
 }
 private fun biometric(){
  val flags=BiometricManager.Authenticators.BIOMETRIC_STRONG
  if(BiometricManager.from(this).canAuthenticate(flags)!=BiometricManager.BIOMETRIC_SUCCESS){message("No enrolled strong biometric authenticator. Use manual verification in the final product.");return}
  val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
   override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){message("Device biometric accepted. This is a hardware test, not employee identity verification.")}
   override fun onAuthenticationError(code:Int,err:CharSequence){message("Biometric test not completed: "+err)}
   override fun onAuthenticationFailed(){message("Biometric not recognised.")}
  })
  prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("HLS biometric hardware test").setSubtitle("No biometric data is stored").setAllowedAuthenticators(flags).setNegativeButtonText("Cancel").build())
 }
 private fun displayQr(){
  closeQr()
  val expires=System.currentTimeMillis()+90000
  val matrix=QRCodeWriter().encode("HLSSTAFFPILOT:1:"+UUID.randomUUID()+":"+expires,BarcodeFormat.QR_CODE,512,512)
  val bmp=Bitmap.createBitmap(IntArray(512*512){i->if(matrix[i%512,i/512])Color.BLACK else Color.WHITE},512,512,Bitmap.Config.ARGB_8888)
  val d=Dialog(this);qr=d
  val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(16))}
  val label=TextView(this).apply{text="Pilot QR · 90 seconds";textSize=18f};layout.addView(label)
  layout.addView(ImageView(this).apply{setImageBitmap(bmp);adjustViewBounds=true;contentDescription="Temporary pilot QR"})
  d.setContentView(layout);d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.setOnDismissListener{if(qr===d)closeQr()};d.show()
  handler.post(object:Runnable{override fun run(){if(qr!==d)return;val left=expires-System.currentTimeMillis();if(left<=0){closeQr();return};label.text="Pilot QR · "+((left+999)/1000)+"s";handler.postDelayed(this,250)}})
 }
 private fun closeQr(){handler.removeCallbacksAndMessages(null);val d=qr;qr=null;d?.setOnDismissListener(null);d?.dismiss()}
 private fun has(p:String)=ContextCompat.checkSelfPermission(this,p)==PackageManager.PERMISSION_GRANTED
 @android.annotation.SuppressLint("MissingPermission")
 private fun arm(){
  if(!has(Manifest.permission.ACCESS_FINE_LOCATION)||(Build.VERSION.SDK_INT>=29&&!has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))||!NotificationManagerCompat.from(this).areNotificationsEnabled()){message("Precise/background location and notifications must be enabled voluntarily.");return}
  generation++;val g=generation;locationRequest?.cancel();val token=CancellationTokenSource();locationRequest=token;message("Obtaining a fresh test location…")
  try{LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY,token.token).addOnSuccessListener{l->
   if(g!=generation||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return@addOnSuccessListener
   if(l==null||!l.hasAccuracy()||l.accuracy>50||l.isFromMockProvider||android.os.SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos !in 0..30000000000L){message("No suitable fresh GPS fix. Try outdoors.");return@addOnSuccessListener}
   PilotFence.arm(this,l.latitude,l.longitude){message(it)}
  }.addOnFailureListener{if(g==generation)message("Location unavailable; check Google Play Services and settings.")}}catch(_:Exception){message("Location unavailable.")}
 }
 override fun onStop(){generation++;locationRequest?.cancel();closeQr();super.onStop()}
}
