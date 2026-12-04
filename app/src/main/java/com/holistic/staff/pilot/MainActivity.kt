package com.holistic.staff.pilot

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.util.UUID

class PortraitScanner:CaptureActivity()

class MainActivity:FragmentActivity(){
 private val navy=Color.rgb(14,35,58)
 private val teal=Color.rgb(0,109,115)
 private val ink=Color.rgb(23,43,63)
 private val muted=Color.rgb(76,97,116)
 private val bg=Color.rgb(241,246,249)
 private lateinit var body:LinearLayout
 private lateinit var status:TextView
 private lateinit var readiness:TextView
 private lateinit var fence:TextView
 private val handler=Handler(Looper.getMainLooper())
 private val qrHandler=Handler(Looper.getMainLooper())
 private var qr:Dialog?=null
 private var locationRequest:CancellationTokenSource?=null
 private var generation=0
 private var busy=false
 private val seen=mutableMapOf<String,Long>()
 private val permission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
  refresh();message("Permission settings updated. Review readiness before starting.")
 }
 private val credential=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
  message(if(it.resultCode==Activity.RESULT_OK)"Device screen lock confirmed. Pilot only; not employee identity proof." else "Screen lock confirmation cancelled.")
 }
 private val scanner=registerForActivityResult(ScanContract()){r->
  val value=r.contents
  if(value==null){message("Camera test cancelled.");return@registerForActivityResult}
  val parsed=parseQr(value,System.currentTimeMillis())
  if(parsed==null){message("Expired or invalid pilot QR. Generate a fresh code on another device.");return@registerForActivityResult}
  seen.entries.removeAll{it.value<=System.currentTimeMillis()}
  if(seen.containsKey(parsed.first)){message("Repeated code rejected in this running pilot. Production uses server single-use validation.");return@registerForActivityResult}
  if(seen.size>=1000){message("Pilot scan limit reached. Restart the hardware test.");return@registerForActivityResult}
  seen[parsed.first]=parsed.second
  message("Camera QR decoded successfully. Format and expiry checked locally; no attendance recorded.")
 }
 private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
 private fun shape(c:Int,r:Int=18,stroke:Int?=null)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat();if(stroke!=null)setStroke(dp(1),stroke)}
 private fun label(value:String,size:Float,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
  text=value;textSize=size;setTextColor(color);if(bold)setTypeface(typeface,Typeface.BOLD);setLineSpacing(dp(2).toFloat(),1f)
 }
 private fun LinearLayout.space(h:Int){addView(View(this@MainActivity),LinearLayout.LayoutParams(1,dp(h)))}
 private fun panel(parent:LinearLayout,fill:Int=Color.WHITE,pad:Int=18):LinearLayout{
  val c=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(fill);setPadding(dp(pad),dp(pad),dp(pad),dp(pad))}
  parent.addView(c,LinearLayout.LayoutParams(-1,-2));parent.space(12);return c
 }
 private fun action(parent:LinearLayout,title:String,primary:Boolean=false,run:()->Unit){
  val b=Button(this).apply{
   text=title;isAllCaps=false;textSize=15f;minHeight=dp(52);minimumHeight=dp(52);setPadding(dp(12),dp(8),dp(12),dp(8))
   setTextColor(if(primary)Color.WHITE else navy)
   background=shape(if(primary)teal else Color.rgb(233,241,245),12)
   backgroundTintList=null;stateListAnimator=null;setOnClickListener{run()}
  }
  parent.addView(b,LinearLayout.LayoutParams(-1,-2));parent.space(8)
 }
 private fun message(s:String){status.text=s;refresh()}
 private fun has(p:String)=ContextCompat.checkSelfPermission(this,p)==PackageManager.PERMISSION_GRANTED
 private fun biometricCode()=BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
 private fun secureLock()=getSystemService(KeyguardManager::class.java)?.isDeviceSecure==true
 private fun refresh(){
  if(!::readiness.isInitialized)return
  val strong=biometricCode()==BiometricManager.BIOMETRIC_SUCCESS
  val loc=has(Manifest.permission.ACCESS_FINE_LOCATION)
  val back=Build.VERSION.SDK_INT<29||has(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
  val notify=NotificationManagerCompat.from(this).areNotificationsEnabled()
  readiness.text="Identity   "+(if(strong)"Strong biometric ready" else if(secureLock())"Screen lock available" else "Manual verification needed")+
   "\nPrecise location   "+(if(loc)"Allowed" else "Not allowed")+
   "\nBackground location   "+(if(back)"Allowed" else "Not allowed")+
   "\nReminders   "+(if(notify)"Enabled" else "Disabled")
  fence.text=PilotFence.status(this)
 }
 private val ticker=object:Runnable{override fun run(){refresh();handler.postDelayed(this,1000)}}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  val scroll=ScrollView(this).apply{setBackgroundColor(bg);isFillViewport=true}
  body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(18),dp(18),dp(20))}
  scroll.addView(body);setContentView(scroll)
  ViewCompat.setOnApplyWindowInsetsListener(scroll){v,ins->
   val bars=ins.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(0,bars.top,0,bars.bottom);ins
  }
  val hero=panel(body,navy,22)
  hero.addView(label("HOLISTIC  /  LEARNING SYSTEM",12f,Color.rgb(159,230,223),true))
  hero.space(10);hero.addView(label("Smart Staff",32f,Color.WHITE,true))
  hero.addView(label("Campus safety & teaching assurance",16f,Color.rgb(211,229,240)))
  hero.space(14);hero.addView(label("HARDWARE LAB   ·   v0.3.1",12f,Color.rgb(159,230,223),true))
  val report=panel(body)
  report.addView(label("Test console",19f,ink,true));report.space(8)
  status=label("Select a hardware test below.",15f,muted);report.addView(status)
  val identity=panel(body)
  identity.addView(label("01   Identity & access",20f,ink,true));identity.space(6)
  identity.addView(label("Smart verification selects a supported strong biometric or your secure device screen lock.",14f,muted));identity.space(12)
  action(identity,"Verify identity",true){biometric()}
  action(identity,"Use device PIN / pattern / password"){screenLock()}
  action(identity,"Manage device security"){startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))}
  val qrPanel=panel(body)
  qrPanel.addView(label("02   Secure QR laboratory",20f,ink,true));qrPanel.space(6)
  qrPanel.addView(label("Test real QR encoding and portrait camera decoding. Codes expire after 90 seconds.",14f,muted));qrPanel.space(12)
  action(qrPanel,"Generate test QR",true){displayQr()}
  action(qrPanel,"Scan with camera"){scanner.launch(ScanOptions().setCaptureActivity(PortraitScanner::class.java).setOrientationLocked(true).setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Align pilot QR within the frame").setBeepEnabled(false).setBarcodeImageEnabled(false))}
  action(qrPanel,"Run QR self-check on this phone"){selfCheck()}
  val campus=panel(body)
  campus.addView(label("03   Campus boundary laboratory",20f,ink,true));campus.space(8)
  fence=label("Checking registration…",16f,teal,true);campus.addView(fence);campus.space(8)
  campus.addView(label("Voluntary local test: 150 metres, 15 minutes. No GPS coordinates or attendance are uploaded.",14f,muted));campus.space(12)
  action(campus,"Start boundary test",true){arm()}
  action(campus,"Stop boundary test"){generation++;locationRequest?.cancel();busy=false;PilotFence.stop(this);message("Boundary test stopped.")}
  action(campus,"Check fresh GPS quality"){checkGps(false)}
  val setup=panel(body)
  setup.addView(label("Device readiness",20f,ink,true));setup.space(8)
  readiness=label("",14f,muted);setup.addView(readiness);setup.space(12)
  action(setup,"Enable precise location"){permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))}
  action(setup,"Review background location"){if(Build.VERSION.SDK_INT==29)permission.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))else if(Build.VERSION.SDK_INT>=30)appSettings() else message("Background permission is not separate on this Android version.")}
  action(setup,"Enable reminders"){if(Build.VERSION.SDK_INT>=33)permission.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))else appSettings()}
  action(setup,"Open app settings"){appSettings()}
  body.addView(label("PRIVATE TEST ENVIRONMENT  •  Not connected to employee records. Location data is used only for the local test. Production attendance and live monitoring are not enabled in this build.",13f,muted))
  refresh()
 }
 private fun appSettings(){startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+packageName)))}
 private fun biometric(){
  val flags=BiometricManager.Authenticators.BIOMETRIC_STRONG
  if(biometricCode()!=BiometricManager.BIOMETRIC_SUCCESS){
   if(secureLock()){message("Using your secure device screen lock.");screenLock()}
   else message("Set a secure phone PIN, pattern or password in Device security before verifying.")
   return
  }
  val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
   override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){message("Strong device biometric accepted. No biometric data is stored.")}
   override fun onAuthenticationError(code:Int,err:CharSequence){
    if(code in listOf(BiometricPrompt.ERROR_NEGATIVE_BUTTON,BiometricPrompt.ERROR_HW_UNAVAILABLE,BiometricPrompt.ERROR_HW_NOT_PRESENT,BiometricPrompt.ERROR_NO_BIOMETRICS,BiometricPrompt.ERROR_LOCKOUT,BiometricPrompt.ERROR_LOCKOUT_PERMANENT)&&secureLock()){
     message("Using your secure device screen lock.");screenLock()
    }else message("Verification not completed. Try again or use device security.")
   }
   override fun onAuthenticationFailed(){message("Biometric not recognised. Try again or choose screen lock.")}
  })
  try{prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Verify your identity").setSubtitle("HLS local hardware test").setAllowedAuthenticators(flags).setNegativeButtonText(if(secureLock())"Use screen lock" else "Cancel").build())}
  catch(_:Exception){if(secureLock())screenLock()else message("Set a secure screen lock before verifying.")}
 }
 @Suppress("DEPRECATION")
 private fun screenLock(){
  val km=getSystemService(KeyguardManager::class.java)
  val i=km?.createConfirmDeviceCredentialIntent("HLS device verification","Confirm your phone screen lock")
  if(i==null){message("No secure screen lock configured. Enable one in security settings.");return}
  credential.launch(i)
 }
 private fun parseQr(s:String,now:Long):Pair<String,Long>?{
  if(s.length>128)return null
  val p=s.split(":")
  if(p.size!=4||p[0]!="HLSSTAFFPILOT"||p[1]!="1")return null
  return runCatching{val id=UUID.fromString(p[2]).toString();val expires=p[3].toLong();if(id!=p[2].lowercase()||expires<=now||expires-now>90000)null else id to expires}.getOrNull()
 }
 private fun payload(expires:Long)="HLSSTAFFPILOT:1:"+UUID.randomUUID()+":"+expires
 private fun bitmap(code:String):Bitmap{
  val matrix=QRCodeWriter().encode(code,BarcodeFormat.QR_CODE,512,512)
  return Bitmap.createBitmap(IntArray(512*512){i->if(matrix[i%512,i/512])Color.BLACK else Color.WHITE},512,512,Bitmap.Config.ARGB_8888)
 }
 private fun selfCheck(){
  val now=System.currentTimeMillis();val code=payload(now+90000)
  val result=runCatching{
   val b=bitmap(code);val pixels=IntArray(b.width*b.height);b.getPixels(pixels,0,b.width,0,0,b.width,b.height)
   val decoded=MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(b.width,b.height,pixels)))).text
   decoded==code&&parseQr(decoded,now)!=null&&parseQr(decoded,now+90001)==null&&parseQr("INVALID",now)==null
  }.getOrDefault(false)
  message(if(result)"QR self-check passed: encode, decode, expiry and invalid-code rejection. Camera hardware still requires a scan." else "QR self-check failed.")
 }
 private fun displayQr(){
  closeQr();val expires=System.currentTimeMillis()+90000
  val d=Dialog(this);qr=d
  val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(20),dp(20),dp(20),dp(16))}
  val title=label("Temporary test QR",21f,navy,true);layout.addView(title);layout.space(8)
  val count=label("90 seconds",16f,teal,true);layout.addView(count)
  layout.addView(ImageView(this).apply{setImageBitmap(bitmap(payload(expires)));adjustViewBounds=true;contentDescription="Temporary pilot QR"})
  action(layout,"Close"){closeQr()}
  d.setContentView(layout);d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.setOnDismissListener{if(qr===d)closeQr()};d.show()
  d.window?.setLayout((resources.displayMetrics.widthPixels*0.90).toInt(),-2)
  qrHandler.post(object:Runnable{override fun run(){if(qr!==d)return;val left=expires-System.currentTimeMillis();if(left<=0){closeQr();message("Test QR expired.");return};count.text=((left+999)/1000).toString()+" seconds remaining";qrHandler.postDelayed(this,250)}})
 }
 private fun closeQr(){qrHandler.removeCallbacksAndMessages(null);val d=qr;qr=null;d?.setOnDismissListener(null);d?.dismiss()}
 private fun arm(){if(!has(Manifest.permission.ACCESS_FINE_LOCATION)||(Build.VERSION.SDK_INT>=29&&!has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))||!NotificationManagerCompat.from(this).areNotificationsEnabled()){message("Enable precise location, background location and reminders first. See Device readiness.");return};checkGps(true)}
 @android.annotation.SuppressLint("MissingPermission")
 private fun checkGps(startFence:Boolean){
  if(!has(Manifest.permission.ACCESS_FINE_LOCATION)){message("Precise location permission is required.");return}
  if(busy){message("A GPS request is already in progress.");return}
  generation++;val g=generation;locationRequest?.cancel();val token=CancellationTokenSource();locationRequest=token;busy=true;message("Checking a fresh GPS fix…")
  handler.postDelayed({if(generation==g&&busy){token.cancel();busy=false;generation++;message("GPS request timed out. Try outdoors or check location settings.")}},20000)
  try{LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY,token.token).addOnSuccessListener{l->
   if(g!=generation||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return@addOnSuccessListener
   busy=false
   if(l==null||!l.hasAccuracy()||l.accuracy<=0||l.accuracy>50||l.isFromMockProvider||SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos !in 0..30000000000L){message("GPS fix unavailable, stale, simulated or too imprecise. Try outdoors.");return@addOnSuccessListener}
   if(startFence){PilotFence.arm(this,l.latitude,l.longitude){if(g==generation)message(it)}}else message("Fresh GPS quality accepted: ±"+l.accuracy.toInt()+" m. Coordinates not displayed or stored.")
  }.addOnFailureListener{if(g==generation){busy=false;message("Location unavailable; check settings and Google Play Services.")}}}catch(_:Exception){busy=false;message("Location unavailable.")}
 }
 override fun onResume(){super.onResume();handler.removeCallbacks(ticker);handler.post(ticker)}
 override fun onStop(){generation++;busy=false;locationRequest?.cancel();handler.removeCallbacksAndMessages(null);closeQr();super.onStop()}
}
