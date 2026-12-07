package io.cameraprobe.scanner

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Numeric policy independent of Android. ISO*time is a relative, not calibrated, exposure proxy. */
object ProExposure {
    data class Limits(val isoMin:Int,val isoMax:Int,val timeMin:Long,val timeMax:Long,val frameMax:Long,val frameMin:Long)
    data class Scene(val highlights:Double,val shadows:Double,val motion:Double,val valid:Boolean,val mean:Double=0.5,val regions:RegionalMeter.Stats?=null,val regionalAdvice:RegionalMeter.Advice?=null)
    data class Decision(val iso:Int,val timeNs:Long,val frameNs:Long,val reason:String)
    fun manual(l:Limits,iso:Int,time:Long):Decision?{
        if(l.isoMin<=0||l.isoMax<l.isoMin||l.timeMin<=0||l.timeMax<l.timeMin||l.frameMax<l.timeMin||l.frameMin<0||l.frameMin>l.frameMax)return null
        val t=time.coerceIn(l.timeMin,minOf(l.timeMax,l.frameMax))
        return Decision(iso.coerceIn(l.isoMin,l.isoMax),t,maxOf(t,l.frameMin),"Manual")
    }
    fun choose(l:Limits,aeIso:Int,aeTime:Long,scene:Scene,ev:Double):Decision?{
        if(!scene.valid||aeIso<=0||aeTime<=0||!ev.isFinite()||!scene.motion.isFinite()||!scene.highlights.isFinite()||!scene.shadows.isFinite()||!scene.mean.isFinite())return null
        val dim=scene.mean<0.34 && scene.highlights<0.015
        val cap=when{scene.motion>0.10->8_333_333L;scene.motion>0.045->16_666_667L;dim&&scene.motion<0.018->66_666_667L;else->33_333_333L}
        val highEv=if(scene.highlights>0.04)-0.4 else if(scene.highlights>0.015)-0.2 else if(dim&&scene.shadows>0.18)0.2 else 0.0
        val target=aeIso.toDouble()*aeTime*2.0.pow((ev.coerceIn(-2.0,2.0)+highEv).coerceIn(-2.5,2.0))
        val valid=manual(l,aeIso,aeTime)?:return null
        val upper=minOf(l.timeMax,l.frameMax,cap).coerceAtLeast(l.timeMin)
        val t=(target/l.isoMin).roundToLong().coerceIn(l.timeMin,upper)
        // Fall back rather than silently underexposing by more than 0.45 EV.
        if(target>l.isoMax.toDouble()*t*2.0.pow(0.45))return null
        val iso=(target/t).roundToInt().coerceIn(l.isoMin,l.isoMax)
        val reason=when{target>iso.toDouble()*t*1.2->"Low light: motion/noise trade-off";scene.highlights>0.015->"Highlight protection";scene.motion>0.045->"Motion priority";dim->"Low light · noise priority";else->"Low ISO priority"}
        return valid.copy(iso=iso,timeNs=t,frameNs=maxOf(t,l.frameMin),reason=reason)
    }
}
