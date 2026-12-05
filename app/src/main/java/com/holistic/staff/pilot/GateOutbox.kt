package com.holistic.staff.pilot

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Persistent, coordinate-free, account/device-scoped gate events. Never store credentials. */
internal object GateOutbox {
 private const val ALIAS="hls_gate_outbox_v1"
 private const val MAX_AGE=86400000L
 private fun scope(a:GateAuth)=a.school+"/"+a.device+"/"
 private fun prefs(c:Context)=c.getSharedPreferences("gate_outbox_v1",Context.MODE_PRIVATE)
 private fun key():SecretKey {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  return (ks.getKey(ALIAS,null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
   init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  }.generateKey()
 }
 private fun encrypt(name:String,value:JSONObject):String {
  val cipher=Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.ENCRYPT_MODE,key());cipher.updateAAD(name.toByteArray())
  return Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+"."+Base64.encodeToString(cipher.doFinal(value.toString().toByteArray()),Base64.NO_WRAP)
 }
 private fun decrypt(name:String,encoded:String):JSONObject {
  val parts=encoded.split(".");require(parts.size==2)
  val cipher=Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));cipher.updateAAD(name.toByteArray())
  return JSONObject(String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8))
 }
 @Synchronized fun list(c:Context,a:GateAuth):List<JSONObject> {
  val p=prefs(c);val now=System.currentTimeMillis()
  return p.all.entries.filter{it.key.startsWith(scope(a))}.mapNotNull{(name,value)->
   val event=decrypt(name,value as String)
   val age=now-Instant.parse(event.getString("seen_at")).toEpochMilli()
   if(age>MAX_AGE){check(p.edit().remove(name).commit());null}else event
  }.sortedBy{it.getString("seen_at")}
 }
 @Synchronized fun add(c:Context,a:GateAuth,event:JSONObject) {
  val clean=JSONObject()
  for(k in listOf("id","direction","seen_at","shift_id","revision","notice_version","fence_revision"))clean.put(k,event.getString(k))
  java.util.UUID.fromString(clean.getString("id"))
  require(clean.getString("direction") in listOf("entry","exit"))
  require(list(c,a).size<250){"Offline queue full"}
  val name=scope(a)+clean.getString("id")
  check(prefs(c).edit().putString(name,encrypt(name,clean)).commit()){"Offline storage unavailable"}
 }
 @Synchronized fun remove(c:Context,a:GateAuth,id:String) {
  java.util.UUID.fromString(id);check(prefs(c).edit().remove(scope(a)+id).commit())
 }
 @Synchronized fun prepareReview(c:Context,a:GateAuth,id:String,kind:String):JSONObject {
  val event=list(c,a).firstOrNull{it.getString("id")==id}?:error("Record no longer pending")
  require(System.currentTimeMillis()-Instant.parse(event.getString("seen_at")).toEpochMilli()>120000L)
  require(kind in if(event.getString("direction")=="entry")listOf("arrival","return") else listOf("departure","temporary_exit"))
  require(!event.has("review_kind")||event.getString("review_kind")==kind)
  event.put("review_kind",kind)
  val name=scope(a)+id
  check(prefs(c).edit().putString(name,encrypt(name,event)).commit())
  return event
 }
 /** Same UUID on retries. Never convert old estimates into confirmed attendance. */
 fun flush(c:Context,a:GateAuth):Int {
  val events=list(c,a)
  for(e in events.filter{!it.has("review_kind") && (System.currentTimeMillis()-Instant.parse(it.getString("seen_at")).toEpochMilli()) in -5000L..115000L}.take(4)){
   val age=System.currentTimeMillis()-Instant.parse(e.getString("seen_at")).toEpochMilli()
   if(age !in -5000L..115000L)continue
   val saved=try{a.call("gate_event_v2",e).optBoolean("saved")}catch(_:Exception){false}
   if(saved)remove(c,a,e.getString("id"))
  }
  return list(c,a).size
 }
}
