package com.holistic.staff.pilot
import android.Manifest
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.view.View
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.UUID
import java.util.concurrent.Executors

class CampusActivity:FragmentActivity(){
 private val navy=Color.rgb(14,35,58)
 private val teal=Color.rgb(0,109,115)
 private val muted=Color.rgb(76,97,116)
 private val ink=Color.rgb(23,43,63)
 private val bg=Color.rgb(241,246,249)
 private val appCode="HAI-STAFF-PILOT"
 private val worker=Executors.newSingleThreadExecutor()
 private var token=""
 private var schoolId=""
 private var schoolCode="HAIL"
 private var loginId=""
 private var accountId=""
 private var deviceId=""
 private var proof=""
 private var generation=0
 private var busy=false
 private var home=JSONObject()
 private var page="Home"
 private var root:LinearLayout?=null
 private var content:LinearLayout?=null
 private var feedback:TextView?=null
 private var locationToken:CancellationTokenSource?=null
 private var latestReply=""
 private var replyView:TextView?=null
 private var permissionGeneration=-1
 private fun rememberReply(message:String){
  val time=android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date())
  latestReply="$time · $message"
  replyView?.text=latestReply
  tell(message)
 }
 private fun schoolStatus(value:Any){
  val status=obj(value).optString("status").trim()
  if(status.isEmpty() || status=="null"){tell("The school returned no status. Check again.");return}
  rememberReply(status.replace('_',' ').replaceFirstChar{it.uppercase()})
 }
 private var pendingConfig:JSONObject?=null
 private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
  if(permissionGeneration==generation && token.isNotBlank()){
   permissionGeneration=-1
   if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)beginPresence()
   else tell("Precise location is required to check the campus boundary. Enable it in the phone’s app permissions and try again.")
  }
 }
 private val lock=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
  val c=pendingConfig;pendingConfig=null
  if(it.resultCode==Activity.RESULT_OK&&c!=null)freshPresence(c) else tell("Presence check cancelled.")
 }
 private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
 private fun shape(c:Int,r:Int=16)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
 private fun txt(s:String,size:Float=15f,c:Int=ink,b:Boolean=false)=TextView(this).apply{text=s;textSize=size;setTextColor(c);if(b)setTypeface(typeface,Typeface.BOLD);setLineSpacing(dp(2).toFloat(),1f)}
 private fun LinearLayout.gap(h:Int){addView(View(this@CampusActivity),LinearLayout.LayoutParams(1,dp(h)))}
 private fun panel(p:LinearLayout,c:Int=Color.WHITE):LinearLayout{
  val x=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(16));background=shape(c)}
  p.addView(x,LinearLayout.LayoutParams(-1,-2));p.gap(10);return x
 }
 private fun button(p:LinearLayout,s:String,primary:Boolean=false,fn:()->Unit){val b=Button(this).apply{text=s;isAllCaps=false;textSize=14f;setTextColor(if(primary)Color.WHITE else navy);background=shape(if(primary)teal else Color.rgb(228,239,243),12);backgroundTintList=null;stateListAnimator=null;minHeight=dp(48);setOnClickListener{fn()}};p.addView(b,LinearLayout.LayoutParams(-1,-2));p.gap(6)}
 private fun field(p:LinearLayout,h:String,initial:String="",password:Boolean=false):EditText{
  val e=EditText(this).apply{hint=h;setText(initial);textSize=16f;isSingleLine=true;inputType=if(password)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT;setPadding(dp(12),dp(10),dp(12),dp(10));background=shape(Color.rgb(237,244,247),12);if(password){if(android.os.Build.VERSION.SDK_INT>=26)setAutofillHints(View.AUTOFILL_HINT_PASSWORD);isSaveEnabled=false}}
  p.addView(e,LinearLayout.LayoutParams(-1,-2));p.gap(8);return e
 }
 private fun j(vararg p:Pair<String,Any?>)=JSONObject().apply{p.forEach{put(it.first,it.second?:JSONObject.NULL)}}
 private fun tell(s:String){feedback?.text=s}
 private fun safe(s:String)=when(s){"P0001"->"The school could not accept this change. For a fence, check for repeated or crossing corners and reopen the latest survey. Save the fence before enabling attendance.";"activation_required"->"Activate your existing HLS account first in your official app.";"app_access_not_granted"->"Pilot access is not approved. Ask your school administrator.";"invalid_credentials"->"Invalid Login ID or password.";"account_temporarily_locked"->"Account temporarily locked.";"invalid_or_expired_device_approval_code"->"Invalid or expired device approval code.";"session_expired","invalid_session","PGRST301"->"Session expired. Sign in again.";"registered_guardian_phone_required","otp_not_dispatched"->"No SMS was sent. Ask the school to verify this account’s registered number and Smart Staff access.";"account_activation_required"->"Activate this account before requesting device approval.";"sms_provider_unavailable"->"The SMS provider did not accept this request.";"too_many_requests"->"Too many requests. Wait before requesting another code.";"42501"->"Access denied or session expired. Check approval and sign in again.";else->"Request could not be completed. Check connectivity or contact your administrator."}

 private fun post(path:String,body:JSONObject,bearer:String=token):Any=StaffNetwork.post(path,body,bearer)
 private fun obj(x:Any)=x as? JSONObject?:throw ApiError("invalid_response")
 private fun array(x:Any)=x as? JSONArray?:throw ApiError("invalid_response")
 private fun rpc(action:String,data:JSONObject=JSONObject()):Any=post("/rest/v1/rpc/academy_staff_pilot_request",j("p_school" to schoolId,"p_device" to deviceId,"p_proof" to proof,"p_action" to action,"p_data" to data))
 private fun launch(label:String,task:()->Any,success:(Any)->Unit){
  if(busy){tell("Request already in progress.");return}
  busy=true;val g=generation;tell(label+"…")
  worker.execute{
   val result=runCatching{task()}
   runOnUiThread{
    if(isDestroyed||g!=generation)return@runOnUiThread
    busy=false
    result.fold({v->runCatching{success(v)}.onFailure{tell("Unexpected server response. Try again.")}},{e->tell(if(e is ApiError)safe(e.code) else "Network or device operation unavailable. Try again.")})
   }
  }
 }
 private fun keystoreProof(account:String):String{
  UUID.fromString(account)
  val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  val alias="hls_pilot_device_v1"
  val key=if(store.containsAlias(alias))store.getKey(alias,null) as SecretKey else KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  }.generateKey()
  val prefs=getSharedPreferences("pilot_secure_device",MODE_PRIVATE)
  val saved=prefs.getString(account,null)
  if(saved!=null){val parts=saved.split(".");val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));c.updateAAD(account.toByteArray());return String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)}
  val bytes=ByteArray(32);SecureRandom().nextBytes(bytes);val value=bytes.joinToString(""){String.format("%02x",it.toInt() and 255)}
  val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key);c.updateAAD(account.toByteArray())
  val enc=Base64.encodeToString(c.iv,Base64.NO_WRAP)+"."+Base64.encodeToString(c.doFinal(value.toByteArray()),Base64.NO_WRAP)
  if(!prefs.edit().putString(account,enc).commit())throw ApiError("storage_error")
  return value
 }
 override fun onCreate(b:Bundle?){super.onCreate(b);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);loginPage()}
 private fun scaffold(title:String,subtitle:String,nav:Boolean):LinearLayout{
  val outer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(bg)}
  root=outer;setContentView(outer)
  ViewCompat.setOnApplyWindowInsetsListener(outer){v,ins->val b=ins.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(0,b.top,0,b.bottom);ins}
  val header=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=shape(navy,0);setPadding(dp(20),dp(15),dp(20),dp(16))}
  header.addView(txt("HOLISTIC LEARNING SYSTEM  /  STAFF",11f,Color.rgb(159,230,223),true));header.gap(6);header.addView(txt(title,26f,Color.WHITE,true));header.addView(txt(subtitle,13f,Color.rgb(211,229,240)));outer.addView(header)
  val scroll=ScrollView(this).apply{isFillViewport=true};val p=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(14),dp(14),dp(12))}
  scroll.addView(p);outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));content=p
  feedback=txt("Academy staff workspace",13f,muted);feedback?.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;outer.addView(feedback,1);feedback?.setPadding(dp(16),dp(6),dp(16),dp(6))
  if(nav){val bar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setBackgroundColor(Color.WHITE);setPadding(dp(3),dp(5),dp(3),dp(5))}
   for(t in listOf("Home","Campus","Safety","More")){bar.addView(Button(this).apply{text=t;isAllCaps=false;textSize=12f;setTextColor(if(t==page)teal else ink);background=shape(if(t==page)Color.rgb(220,241,239)else Color.WHITE,12);backgroundTintList=null;setOnClickListener{page=t;dashboard()}},LinearLayout.LayoutParams(0,dp(52),1f))}
   outer.addView(bar)}
  return p
 }
 private fun loginPage(){
  page="Home";val p=scaffold("Smart Staff","Campus safety & teaching assurance",false)
  val box=panel(p);box.addView(txt("Welcome",21f,ink,true));box.gap(5);box.addView(txt("Sign in with your existing Academy Login ID. Only approved pilot accounts can enter.",14f,muted));box.gap(12)
  val school=field(box,"School code","HAIL");val login=field(box,"Login ID",intent.getStringExtra("login_id").orEmpty()).apply{isEnabled=false};val pass=field(box,"Password",password=true)
  button(box,"Secure sign in",true){
   val sc=school.text.toString().trim().uppercase();val li=login.text.toString().trim().uppercase();val pw=pass.text.toString()
   if(sc.isBlank()||li.isBlank()||pw.isBlank()){tell("Enter school code, Login ID and password.");return@button}
   pass.text.clear()
   launch("Signing in",{obj(post("/functions/v1/ecosystem-account-access",j("action" to "login","school_code" to sc,"app_code" to appCode,"login_id" to li,"password" to pw),""))}){v->
    val r=obj(v);val identity=r.getJSONObject("identity");val sess=r.getJSONObject("session");val aid=identity.getString("account_id")
    if(aid!=intent.getStringExtra("account_id") || identity.getJSONObject("school").getString("id")!=intent.getStringExtra("school_id")){tell("Sign in with the same school account as your role app.");return@launch}
    token=sess.getString("access_token");schoolId=identity.getJSONObject("school").getString("id");schoolCode=sc;loginId=li;accountId=aid
    enrollPage()
   }
  }
  p.addView(txt("Existing account activation and password reset remain in the official HLS applications.",13f,muted))
 }
 private fun enrollPage(){
  val p=scaffold("Device approval","Protect your school account",false)
  val box=panel(p);box.addView(txt("Register this installation",20f,ink,true));box.addView(txt("New devices may require the existing HLS eight-digit device approval code. The app does not store your password or session token on disk.",14f,muted));box.gap(12)
  box.addView(txt("Signed in as "+loginId,16f,ink,true));val otp=field(box,"8-digit device approval code").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER}
  button(box,"Verify device",true){
   val code=otp.text.toString().trim();if(code.isNotEmpty()&&!code.matches(Regex("[0-9]{8}"))){tell("Enter the eight digits from the device approval SMS.");return@button}
   launch("Verifying device",{
    val dk=keystoreProof(accountId);val r=obj(post("/functions/v1/ecosystem-enroll-device",j("school_code" to schoolCode,"app_code" to appCode,"device_key" to dk,"platform" to "android","app_version" to "0.5.0-embedded","account_id" to accountId,"approval_code" to code)))
    j("response" to r,"proof" to dk)
   }){v->val r=obj(v);val enrolled=r.getJSONObject("response");proof=r.getString("proof");deviceId=enrolled.optString("device_id")
    if(enrolled.optBoolean("device_approval_required",true)||enrolled.optString("trust_status")!="trusted"||enrolled.optString("install_status")!="active"){tell("Device approval required. Request a code below, then verify.");return@launch}
    loadHome()
   }
  }
  var requested=false
  button(box,"Request or resend approval SMS"){
   AlertDialog.Builder(this).setTitle(if(requested)"Code not received? Request again" else "Request verification code?").setMessage("This uses the school's existing SMS verification service and may consume SMS credit.").setNegativeButton("Cancel",null).setPositiveButton("Request"){_,_->
    launch("Requesting code",{post("/functions/v1/ecosystem-request-otp",j("school_code" to schoolCode,"login_id" to loginId,"app_code" to appCode,"account_id" to accountId,"purpose" to "device_approval","not_received" to requested))}){requested=true;val reply=obj(it);val mask=reply.optString("destination_mask").takeUnless{it.isBlank()||it=="null"}?:"your registered number";tell(if(reply.optString("status")=="already_requested")"An earlier code for $loginId is still valid. Check $mask." else "SMS provider accepted the request for $loginId at $mask.")}
   }.show()
  }
  button(box,"Sign out"){signOut()}
 }
 private fun loadHome(){launch("Loading authorised dashboard",{rpc("home")}){home=obj(it);dashboard()}}
 private fun signOut(){
  stopService(Intent(this,GateService::class.java))
  generation++;latestReply="";replyView=null;permissionGeneration=-1;busy=false;locationToken?.cancel();pendingConfig=null
  val old=token;token="";proof="";deviceId="";schoolId="";accountId="";home=JSONObject();loginPage()
  if(old.isNotBlank())worker.execute{runCatching{post("/auth/v1/logout?scope=local",JSONObject(),old)}}
 }
 private fun confirm(title:String,message:String,fn:()->Unit){AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("Cancel",null).setPositiveButton("Confirm"){_,_->fn()}.show()}
 private val gatePermission=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){grants->
  if(grants[Manifest.permission.ACCESS_FINE_LOCATION]==true && token.isNotBlank())startGate() else tell("Precise location is needed for gate recording.")}
 private fun startGate(){
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){gatePermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION));return}
  launch("Checking gate and shift",{rpc("gate_watch_v2")}){v->val c=obj(v)
   if(!c.optBoolean("ready")){tell("A saved school gate, enabled campus monitoring and a current scheduled shift within work hours are required.");return@launch}
   confirm("Start gate recording?","Your phone will check location during this shift, including while locked. Only estimated gate entry and exit times are sent to your school. Pending events are encrypted on this device if disconnected. Stop at any time from the notification."){
    GateService.session=GateAuth(token,schoolId,deviceId,proof);GateService.initial=c
    startForegroundService(Intent(this,GateService::class.java));tell("Gate recording requested. Check the ongoing notification.")
   }
  }
 }
 private fun pendingGateRecords(p:LinearLayout){
  val a=GateAuth(token,schoolId,deviceId,proof)
  launch("Synchronising recent gate records",{GateOutbox.flush(this,a);GateOutbox.list(this,a)}){v->
   @Suppress("UNCHECKED_CAST") val rows=v as List<JSONObject>
   val box=resultPanel(p);box.addView(txt("Pending gate records",18f,ink,true))
   box.addView(txt("Recent crossings retry with the original identifier. Older estimates may be submitted as unverified attendance for school review, not as confirmed presence. Check gate history first. Local pending records expire after 24 hours.",14f,muted))
   if(rows.isEmpty())box.addView(txt("No pending gate records."))
   for(event in rows){
    val id=event.getString("id");val direction=event.getString("direction")
    val stamp=java.time.Instant.parse(event.getString("seen_at"))
    box.addView(txt(direction.replaceFirstChar{it.uppercase()}+" · "+stamp.atZone(java.time.ZoneId.of("Africa/Accra")).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm:ss")),15f,ink,true))
    if(System.currentTimeMillis()-stamp.toEpochMilli()<=120000L){box.addView(txt("Awaiting gate confirmation. Retry when connected.",14f,muted));continue}
    val choices=if(direction=="entry")arrayOf("arrival","return") else arrayOf("departure","temporary_exit")
    button(box,"Submit for attendance review"){
     val existing=event.optString("review_kind")
     val allowed=if(existing.isBlank())choices else arrayOf(existing)
     AlertDialog.Builder(this).setTitle("Select the actual attendance event").setItems(allowed.map{it.replace('_',' ')}.toTypedArray()){_,i->
      val kind=allowed[i]
      confirm("Submit unverified attendance?","Confirm that this accurately describes your own movement. This is an estimated time, not proof of attendance. School management must review it."){
       launch("Submitting attendance for review",{
        val e=GateOutbox.prepareReview(this,a,id,kind)
        val payload=j("id" to id,"shift_id" to e.getString("shift_id"),"captured_at" to e.getString("seen_at"),"kind" to kind,"notice_version" to e.getString("notice_version"),"confirm" to true)
        val reply=a.call("offline_attendance",payload)
        check(reply.optString("id")==id && reply.optString("evidence")=="uncertain")
        GateOutbox.remove(this,a,id);reply
       }){reply->rememberReply("Submitted for school review: "+obj(reply).optString("state"));dashboard()}
      }
     }.setNegativeButton("Cancel",null).show()
    }
   }
  }
 }
 private fun gateTools(p:LinearLayout,admin:Boolean,teacher:Boolean,manager:Boolean){
  if(admin)button(p,"Set school gate"){launch("Loading school gate",{rpc("gate_setup")}){v->
   val box=resultPanel(p);val g=obj(v);box.addView(txt("Enter the coordinates of the middle of the gate on the saved school fence.",15f))
   val lat=field(box,"Gate latitude",g.optString("lat"));val lon=field(box,"Gate longitude",g.optString("lon"))
   button(box,"Save school gate"){val a=lat.text.toString().toDoubleOrNull();val b=lon.text.toString().toDoubleOrNull()
    if(a==null||b==null||a !in -90.0..90.0||b !in -180.0..180.0)tell("Enter valid gate coordinates.")
    else launch("Saving school gate",{rpc("gate_save",j("lat" to a,"lon" to b))}){tell("School gate saved.")}
   }
  }}
  if(teacher){button(p,"Start gate recording"){startGate()};button(p,"Stop gate recording"){stopService(Intent(this,GateService::class.java));tell("Gate recording stopped.")};button(p,"Sync pending gate records"){pendingGateRecords(p)}}
  if(manager||teacher)button(p,"Gate crossing history"){launch("Retrieving recent crossings",{rpc("gate_history")}){v->
   val rows=array(v);val box=resultPanel(p);box.addView(txt("Estimated gate crossings",18f,ink,true))
   if(rows.length()==0)box.addView(txt("No recorded crossings yet."))
   for(i in 0 until rows.length()){val r=rows.getJSONObject(i);box.addView(txt(r.optString("display_name")+" · "+r.optString("direction")+" · "+java.time.OffsetDateTime.parse(r.getString("seen_at")).atZoneSameInstant(java.time.ZoneId.of("Africa/Accra")).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm:ss"))))}
  }}
 }
 private fun dashboard(){
  if(token.isBlank()){loginPage();return}
  replyView=null
  val manager=home.optBoolean("manager") && packageName!="com.holisticacademy.teacherlb";val admin=home.optBoolean("administrator") && packageName=="com.holisticacademy.adminap11";val roles=home.optJSONArray("roles")?:JSONArray()
  val teacher=(0 until roles.length()).any{roles.optString(it)=="teacher"}
  val p=scaffold(page,if(manager)"Management workspace" else "Teacher workspace",true)
  when(page){
   "Home"->{val active=home.optBoolean("live_enabled")
    val hero=panel(p,navy)
    hero.addView(txt("My workday",24f,Color.WHITE,true))
    hero.addView(txt(if(active)"Campus presence is open" else "Campus presence is closed",16f,Color.WHITE))
    if(teacher){
     val today=panel(p)
     today.addView(txt("My attendance",20f,ink,true))
     today.gap(8)
     today.addView(txt("Last school response this session",13f,muted))
     replyView=txt(latestReply.ifEmpty{"Check your status to retrieve the school record."},16f,ink,true)
     today.addView(replyView)
     today.gap(10)
     if(active)button(today,"Confirm campus presence",true){beginPresence()}
     button(today,"View my current status"){launch("Checking school record",{rpc("my_status")}){schoolStatus(it)}}
     button(today,"View my schedule"){launch("Loading schedule",{rpc("my_schedule")}){renderSchedule(today,obj(it))}}
    }
    if(manager){
     val overview=panel(p)
     overview.addView(txt("Staff on campus",20f,ink,true))
     button(overview,"Open attendance board",true){launch("Loading campus board",{rpc("board")}){renderBoard(overview,obj(it))}}
    }
    val inbox=panel(p);inbox.addView(txt("Notifications",20f,ink,true));val rows=home.optJSONArray("inbox")?:JSONArray();if(rows.length()==0)inbox.addView(txt("No notifications returned.",14f,muted))
    for(i in 0 until minOf(rows.length(),8)){val n=rows.optJSONObject(i)?:continue;inbox.addView(txt(n.optString("title"),15f,ink,true));inbox.addView(txt(n.optString("body"),14f,muted));inbox.gap(8)}
    button(inbox,"Refresh dashboard",true){loadHome()}
   }
   "Campus"->{val c=panel(p);c.addView(txt("Campus presence",20f,ink,true));c.addView(txt("Only approved school boundaries and current working shifts. No movement trail.",14f,muted));c.gap(10)
    if(admin)button(c,"Survey school fence",true){launch("Loading school fence",{rpc("fence_read")}){fenceEditor(c,obj(it))}}
    gateTools(c,admin,teacher,manager)
    if(admin)button(c,"Campus attendance settings"){launch("Loading campus settings",{rpc("config_read")}){settings(c,obj(it).optJSONObject("policy")?:JSONObject())}}
    if(manager)button(c,"Schedule a teacher shift"){launch("Loading teachers",{rpc("staff_roster")}){shiftForm(c,array(it))}}
    if(manager)button(c,"Refresh management board",true){launch("Loading campus board",{rpc("board")}){renderBoard(c,obj(it))}}
    if(teacher){button(c,"Check my current presence",true){launch("Checking status",{rpc("my_status")}){schoolStatus(it)}};button(c,"Confirm presence on campus"){beginPresence()};button(c,"Pause my presence"){stopService(Intent(this,GateService::class.java));launch("Pausing",{rpc("pause_presence")}){rememberReply("Presence paused.")}};button(c,"My schedule"){launch("Loading schedule",{rpc("my_schedule")}){renderSchedule(c,obj(it))}}}
    if(!home.optBoolean("tracking_enabled"))c.addView(txt("School tracking is disabled. The administrator must approve campus settings separately.",14f,muted))
   }
   "Safety"->{val c=panel(p);c.addView(txt("Staff assistance",20f,ink,true));c.addView(txt("For immediate danger, contact local emergency services and school management directly. This in-app request is not emergency dispatch and may not be seen immediately.",14f,muted));c.gap(10)
    button(c,"Request school assistance",true){val options=arrayOf("Medical","Security","Other");AlertDialog.Builder(this).setTitle("Type of assistance").setItems(options){_,i->confirm("Send request?","Notify authorised school management. No GPS coordinates are included."){launch("Submitting assistance",{rpc("request_assistance",j("id" to UUID.randomUUID().toString(),"category" to options[i].lowercase(),"confirm" to true))}){tell("Request recorded: "+obj(it).optString("state")+". Contact management directly if urgent.")}}}.setNegativeButton("Cancel",null).show()}
    button(c,"Refresh assistance inbox"){launch("Loading requests",{rpc("assistance_inbox")}){renderSafety(c,array(it),manager)}}
   }
   else->{val c=panel(p);c.addView(txt("Account & device",20f,ink,true));if(admin)button(c,"Manage staff access",true){launch("Loading staff roster",{rpc("pilot_roster")}){renderRoster(c,array(it))}};button(c,"Sign out"){signOut()};c.addView(txt("Pilot data stays in memory. Encrypted device proof and pending gate events may be retained on this phone. No movement trail or session token is stored.",14f,muted))}
  }
 }
 private val fencePermissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){grants->
  tell(if(grants[Manifest.permission.ACCESS_FINE_LOCATION]==true)"Location enabled. Tap Capture this corner." else "Allow precise location or enter each corner manually.")}
 private fun fenceEditor(parent:LinearLayout,stored:JSONObject){
  val box=resultPanel(parent);box.addView(txt("School fence",20f,ink,true))
  box.addView(txt("Walk around the perimeter in order. At each corner or bend, capture your position or enter latitude, longitude on a separate line. The last corner connects to the first.",14f,muted))
  val vertices=stored.optJSONArray("vertices")?:JSONArray()
  val revision=stored.optString("revision","")
  val prefs=getSharedPreferences("fence_survey",MODE_PRIVATE)
  val draftKey=schoolId+"/"+accountId+"/"+revision
  val saved=(0 until vertices.length()).joinToString("\n"){val v=vertices.getJSONArray(it);v.getString(0)+", "+v.getString(1)}
  val edit=field(box,"Latitude, longitude",prefs.getString(draftKey,saved)?:saved)
  edit.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE;edit.setSingleLine(false);edit.minLines=4;edit.maxLines=12
  edit.addTextChangedListener(object:android.text.TextWatcher{
   override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
   override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){prefs.edit().putString(draftKey,s.toString()).apply()}
   override fun afterTextChanged(s:android.text.Editable?){}
  })
  button(box,"Capture this corner"){
   if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){fencePermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION));return@button}
   locationToken?.cancel();val ct=CancellationTokenSource();locationToken=ct;val g=generation;tell("Getting a fresh GPS position…")
   val timer=android.os.Handler(android.os.Looper.getMainLooper());timer.postDelayed({if(!ct.token.isCancellationRequested){ct.cancel();if(edit.isAttachedToWindow)tell("No fresh position. Retry in an open area.")}},25000)
   LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY,ct.token).addOnSuccessListener{l->
    if(g!=generation||ct.token.isCancellationRequested||!edit.isAttachedToWindow)return@addOnSuccessListener
    ct.cancel();timer.removeCallbacksAndMessages(null)
    if(l==null||l.isFromMockProvider||!l.hasAccuracy()||l.accuracy !in 0.1f..10f||(SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos) !in 0L..15000000000L){tell("GPS is too uncertain for this corner. Retry or enter surveyed coordinates.");return@addOnSuccessListener}
    edit.setText((edit.text.toString().trim()+"\n"+String.format(java.util.Locale.US,"%.7f, %.7f",l.latitude,l.longitude)).trim());edit.setSelection(edit.length());tell("Corner added. GPS accuracy ±"+l.accuracy.toInt()+" m.")
   }.addOnFailureListener{ct.cancel();timer.removeCallbacksAndMessages(null);if(edit.isAttachedToWindow)tell("GPS unavailable. Retry or enter the corner coordinates.")}
  }
  button(box,"Preview school fence",true){
   val v=runCatching{JSONArray().apply{edit.text.toString().lineSequence().filter{it.isNotBlank()}.forEach{line->
    val pair=line.split(',');require(pair.size==2);val lat=pair[0].trim().toDouble();val lon=pair[1].trim().toDouble()
    require(lat in -89.0..89.0 && lon in -180.0..180.0);put(JSONArray().put(lat).put(lon))
   };require(length() in 3..96)}}.getOrNull()
   if(v==null){tell("Enter 3–96 distinct corners in order, one latitude, longitude pair per line.");return@button}
   val view=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(FencePreview(this@CampusActivity,v),LinearLayout.LayoutParams(-1,dp(260)));addView(txt("Saving this outline pauses live presence for review. A gate outside the new fence edge must be set again.",14f,muted))}
   AlertDialog.Builder(this).setTitle("Fence · "+v.length()+" corners").setView(view).setNegativeButton("Edit corners",null).setPositiveButton("Save school fence"){_,_->
    val data=j("vertices" to v);if(revision.isNotEmpty())data.put("revision",revision)
    launch("Validating and saving fence",{rpc("fence_save",data)}){prefs.edit().remove(draftKey).apply();home.put("live_enabled",false);dashboard();tell("Fence saved. Review campus attendance settings before enabling presence.")}
   }.show()
  }
 }
 private fun settings(parent:LinearLayout,policy:JSONObject){
  val b=resultPanel(parent)
  val active=policy.optBoolean("enabled")
  val live=policy.optBoolean("live_presence_enabled")
  b.addView(txt(if(live)"Campus presence enabled" else "Campus presence paused",18f,ink,true))
  val notice=field(b,"Staff notice version",policy.optString("notice_version",""))
  if(!active){
   val start=field(b,"Work starts (HH:mm, Ghana time)",policy.optString("work_start",""))
   val end=field(b,"Work ends (HH:mm, Ghana time)",policy.optString("work_end",""))
   val days=field(b,"Approved retention in days",policy.optString("retention_days",""))
   button(b,"Save campus settings"){
    val data=runCatching{j("notice_version" to notice.text.toString().trim(),"work_start" to start.text.toString(),"work_end" to end.text.toString(),"retention_days" to days.text.toString().toInt(),"timezone" to "Africa/Accra")}.getOrNull()
    if(data==null){tell("Enter the staff notice version, work hours and retention period.");return@button}
    launch("Saving policy",{rpc("polygon_draft",data)}){loadHome()}
   }
  }
  if(live)button(b,"Pause campus presence"){confirm("Pause campus presence?","Staff will be unable to submit new campus presence signals."){launch("Pausing",{rpc("pause_campus")}){loadHome()}}}
  else if(!policy.isNull("notice_version")){
   val checks=listOf("Campus boundary has been validated","Staff received the live presence notice","Retention period has been approved","I authorise campus presence").map{label->CheckBox(this).apply{text=label;b.addView(this)}}
   button(b,"Enable campus presence"){
    if(checks.any{!it.isChecked}){tell("Complete the four confirmations first.");return@button}
    val data=j("notice_version" to policy.getString("notice_version"),"campus_tested" to true,"staff_informed" to true,"retention_approved" to true,"authorise_activation" to true,"campus_boundary_validated" to true,"staff_notice_includes_live_presence" to true)
    launch("Activating approved policy",{rpc("enable_campus",data)}){loadHome()}
   }
  }
 }
 private fun shiftForm(parent:LinearLayout,staff:JSONArray){
  val b=resultPanel(parent)
  if(staff.length()==0){b.addView(txt("No active teachers are available."));return}
  val picker=Spinner(this);picker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,(0 until staff.length()).map{staff.getJSONObject(it).optString("display_name")});b.addView(picker)
  val day=field(b,"Shift date (YYYY-MM-DD)")
  val start=field(b,"Starts (HH:mm, Ghana time)")
  val end=field(b,"Ends (HH:mm, Ghana time)")
  button(b,"Save teacher shift"){
   val date=day.text.toString().trim()
   val range=runCatching{listOf(start,end).map{java.time.LocalDateTime.parse(date+"T"+it.text.toString().trim()).atZone(java.time.ZoneId.of("Africa/Accra")).toInstant().toString()}}.getOrNull()
   if(range==null){tell("Enter the date as YYYY-MM-DD and both times as HH:mm.");return@button}
   val target=staff.getJSONObject(picker.selectedItemPosition)
   confirm("Save shift for "+target.optString("display_name")+"?",date+" · "+start.text+" to "+end.text){launch("Saving shift",{rpc("schedule_shift",j("membership_id" to target.getString("membership_id"),"starts_at" to range[0],"ends_at" to range[1]))}){tell("Teacher shift saved.");b.removeAllViews()}}
  }
 }
 private fun resultPanel(parent:LinearLayout):LinearLayout{
  val tag="result_panel";val old=parent.findViewWithTag<View>(tag);if(old!=null)parent.removeView(old)
  val b=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;this.tag=tag;setPadding(0,dp(12),0,0)};parent.addView(b);return b
 }
 private fun renderBoard(parent:LinearLayout,r:JSONObject){
  val b=resultPanel(parent);tell("Campus board retrieved.")
  if(!r.optBoolean("enabled")){b.addView(txt("Campus live monitoring disabled.",16f,muted,true));return}
  if(!r.optBoolean("within_hours")){b.addView(txt("Outside authorised work hours.",16f,muted));return}
  val roster=r.optJSONArray("staff")?:JSONArray()
  val staff=(0 until roster.length()).mapNotNull{roster.optJSONObject(it)}
  val confirmed=staff.count{it.optString("presence")=="campus_signal_confirmed"}
  b.addView(txt("Scheduled staff · "+staff.size,18f,ink,true))
  b.addView(txt("$confirmed confirmed · "+(staff.size-confirmed)+" awaiting verification",14f,muted))
  if(staff.isEmpty())return
  val filter=android.widget.CheckBox(this).apply{text="Show only staff awaiting verification"}
  b.addView(filter)
  val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
  b.addView(list)
  fun display(){
   list.removeAllViews()
   for(person in staff){
    val verified=person.optString("presence")=="campus_signal_confirmed"
    if(filter.isChecked && verified)continue
    list.gap(12)
    list.addView(txt(person.optString("display_name"),16f,ink,true))
    list.addView(txt(if(verified)"Campus signal confirmed" else "Awaiting verification",14f,muted))
    if(!person.isNull("scheduled_subject"))list.addView(txt(person.optString("scheduled_subject")+" · "+person.optString("lesson_state").replace('_',' '),14f,muted))
   }
   if(list.childCount==0)list.addView(txt("All scheduled staff have a confirmed campus signal.",14f,muted))
  }
  filter.setOnCheckedChangeListener{_,_->display()}
  display()
 }
 private fun renderSchedule(parent:LinearLayout,r:JSONObject){val b=resultPanel(parent);tell("Schedule retrieved.");for(k in listOf("shifts","lessons")){b.addView(txt(k.replaceFirstChar{it.uppercase()},17f,ink,true));val ar=r.optJSONArray(k)?:JSONArray();if(ar.length()==0)b.addView(txt("None returned.",14f,muted));for(i in 0 until minOf(ar.length(),30)){val x=ar.optJSONObject(i)?:continue;b.addView(txt(x.optString("subject_label","Shift")+" · "+x.optString("starts_at",x.optString("scheduled_start"))+" – "+x.optString("ends_at",x.optString("scheduled_end")),13f,muted));b.gap(5)}}}
 private fun renderSafety(parent:LinearLayout,ar:JSONArray,manager:Boolean){val b=resultPanel(parent);tell("Assistance inbox retrieved.");if(ar.length()==0)b.addView(txt("No recent requests.",14f,muted));for(i in 0 until ar.length()){val x=ar.optJSONObject(i)?:continue;val state=x.optString("state");b.addView(txt(x.optString("display_name")+" · "+x.optString("category"),16f,ink,true));b.addView(txt(state+" · "+x.optString("created_at"),13f,muted));if(manager&&state in listOf("open","acknowledged")){val action=if(state=="open")"acknowledge_assistance"else"resolve_assistance";button(b,if(state=="open")"Acknowledge"else"Resolve"){confirm("Update request?","Record management response."){launch("Updating",{rpc(action,j("id" to x.getString("id")))}){tell("Request updated. Refresh the inbox.")}}}};b.gap(8)}}
 private fun renderRoster(parent:LinearLayout,ar:JSONArray){val b=resultPanel(parent);tell("Pilot roster retrieved.");for(i in 0 until ar.length()){val x=ar.optJSONObject(i)?:continue;b.addView(txt(x.optString("display_name"),16f,ink,true));if(x.optBoolean("pilot_approved"))b.addView(txt("Approved",14f,teal))else button(b,"Approve for pilot"){confirm("Grant 30-day pilot access?","Only existing eligible staff accounts can be approved."){launch("Checking eligibility",{rpc("approve_pilot_member",j("membership_id" to x.getString("membership_id"),"confirm" to true))}){tell("Access request processed. Refresh roster to verify.")}}};b.gap(8)}}
 private fun beginPresence(){
  if(locationToken?.token?.isCancellationRequested==false || pendingConfig!=null){
   tell("A presence check is already in progress.");return
  }
  if(!home.optBoolean("live_enabled")){tell("Live presence is not enabled by your school.");return}
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){permissionGeneration=generation;permissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION));return}
  launch("Checking approved shift",{rpc("campus_polygon")}){v->
   val c=obj(v);if(!c.optBoolean("enabled")||!c.optBoolean("eligible")){tell("No eligible current shift or campus monitoring is disabled.");return@launch}
   confirm("Confirm campus presence","The app will obtain one fresh GPS reading. Only a reading inside the approved campus boundary is sent to the verification engine. No outside-campus coordinates are uploaded. Notice version: "+c.optString("notice_version")){
    verifyCampusIdentity(c)
   }
  }
 }
 private fun verifyCampusIdentity(c:JSONObject){
  if(token.isBlank()||pendingConfig!=null)return
  val g=generation
  pendingConfig=c
  val flags=BiometricManager.Authenticators.BIOMETRIC_STRONG
  if(BiometricManager.from(this).canAuthenticate(flags)!=BiometricManager.BIOMETRIC_SUCCESS){campusScreenLock();return}
  val secure=getSystemService(KeyguardManager::class.java)?.isDeviceSecure==true
  val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
   override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
    if(g!=generation||isDestroyed||token.isBlank())return
    val approved=pendingConfig;pendingConfig=null
    if(approved!=null)freshPresence(approved)
   }
   override fun onAuthenticationError(code:Int,err:CharSequence){
    if(g!=generation||isDestroyed||token.isBlank())return
    if(code in listOf(BiometricPrompt.ERROR_NEGATIVE_BUTTON,BiometricPrompt.ERROR_HW_UNAVAILABLE,BiometricPrompt.ERROR_HW_NOT_PRESENT,BiometricPrompt.ERROR_NO_BIOMETRICS,BiometricPrompt.ERROR_LOCKOUT,BiometricPrompt.ERROR_LOCKOUT_PERMANENT)&&secure){campusScreenLock()}
    else{pendingConfig=null;tell("Identity verification not completed.")}
   }
   override fun onAuthenticationFailed(){tell("Biometric not recognised. Try again or choose screen lock.")}
  })
  try{prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Verify your identity").setSubtitle("Confirm campus presence").setAllowedAuthenticators(flags).setNegativeButtonText(if(secure)"Use screen lock" else "Cancel").build())}
  catch(_:Exception){campusScreenLock()}
 }
 @Suppress("DEPRECATION")
 private fun campusScreenLock(){
  val km=getSystemService(KeyguardManager::class.java)
  val i=km?.createConfirmDeviceCredentialIntent("HLS campus verification","Confirm your device screen lock")
  if(i==null){pendingConfig=null;tell("Set a secure device screen lock or request manual verification.");return}
  lock.launch(i)
 }
 @android.annotation.SuppressLint("MissingPermission")
 private fun freshPresence(c:JSONObject){
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){tell("Location permission unavailable.");return}
  locationToken?.cancel();val ct=CancellationTokenSource();locationToken=ct;val g=generation;tell("Checking fresh on-campus location…")
  val timeout=android.os.Handler(android.os.Looper.getMainLooper());timeout.postDelayed({if(!ct.token.isCancellationRequested){ct.cancel();if(g==generation)tell("GPS timed out. Move closer to an open area and try again.")}},20000)
  try{LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY,ct.token).addOnSuccessListener{l->
   if(ct.token.isCancellationRequested)return@addOnSuccessListener
   ct.cancel();timeout.removeCallbacksAndMessages(null);if(g!=generation||!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))return@addOnSuccessListener
   if(l==null||!l.hasAccuracy()||l.accuracy<=0||l.accuracy>c.optDouble("max_accuracy_m",50.0)||l.isFromMockProvider||SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos !in 0..30000000000L){tell("No usable fresh GPS fix. Presence not confirmed.");return@addOnSuccessListener}
   if(c.schoolFence().classify(l.latitude,l.longitude,l.accuracy.toDouble())!=1){launch("Withholding outside or uncertain signal",{rpc("pause_presence")}){rememberReply("Presence paused. Campus location could not be verified.")};return@addOnSuccessListener}
   val captured=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",java.util.Locale.US).apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.format(java.util.Date(l.time))
   launch("Verifying campus presence",{rpc("publish_presence",j("notice_version" to c.getString("notice_version"),"monitoring_acknowledged" to true,"captured_at" to captured,"latitude" to l.latitude,"longitude" to l.longitude,"accuracy_m" to l.accuracy.toDouble(),"mock_location" to false))}){schoolStatus(it)}
  }.addOnFailureListener{if(ct.token.isCancellationRequested)return@addOnFailureListener;ct.cancel();timeout.removeCallbacksAndMessages(null);if(g==generation)tell("Location unavailable.")}}catch(_:Exception){ct.cancel();timeout.removeCallbacksAndMessages(null);tell("Location unavailable.")}
 }
 override fun onStop(){locationToken?.cancel();super.onStop()}
 override fun onDestroy(){generation++;locationToken?.cancel();worker.shutdownNow();token="";proof="";super.onDestroy()}
}
