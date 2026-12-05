package com.holistic.staff.pilot
import android.content.Context
import android.graphics.*
import android.view.View
import org.json.JSONArray
import kotlin.math.*
internal fun org.json.JSONObject.schoolFence():SchoolFence {
 val vertices=getJSONArray("vertices")
 return SchoolFence(Array(vertices.length()){i->val pair=vertices.getJSONArray(i);doubleArrayOf(pair.getDouble(0),pair.getDouble(1))})
}

internal class FencePreview(context:Context, val corners:JSONArray):View(context){
 override fun onDraw(canvas:Canvas){
  super.onDraw(canvas);val ink=Paint(Paint.ANTI_ALIAS_FLAG);val scale=resources.displayMetrics.density
  canvas.drawColor(Color.rgb(237,246,245));ink.textSize=14*scale;ink.color=Color.DKGRAY
  canvas.drawText("↑ North",12*scale,20*scale,ink)
  val xs=DoubleArray(corners.length()){corners.getJSONArray(it).getDouble(1)*cos(Math.toRadians(corners.getJSONArray(0).getDouble(0)))}
  val ys=DoubleArray(corners.length()){corners.getJSONArray(it).getDouble(0)}
  val west=xs.min();val south=ys.min();val w=xs.max()-west;val h=ys.max()-south
  val zoom=min((width-48*scale)/max(w,1e-8),(height-64*scale)/max(h,1e-8))
  val path=Path()
  fun x(i:Int)=((width-w*zoom)/2+(xs[i]-west)*zoom).toFloat()
  fun y(i:Int)=((height+h*zoom)/2-(ys[i]-south)*zoom).toFloat()
  for(i in xs.indices){if(i==0)path.moveTo(x(i),y(i)) else path.lineTo(x(i),y(i))}
  path.close();ink.color=Color.argb(65,0,130,125);canvas.drawPath(path,ink)
  ink.color=Color.rgb(0,101,101);ink.style=Paint.Style.STROKE;ink.strokeWidth=2*scale;canvas.drawPath(path,ink)
  ink.style=Paint.Style.FILL
  for(i in xs.indices){canvas.drawCircle(x(i),y(i),3*scale,ink);canvas.drawText((i+1).toString(),x(i)+4*scale,y(i)-2*scale,ink)}
 }
}
