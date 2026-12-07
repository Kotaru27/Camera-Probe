package io.cameraprobe.scanner

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A single still-request policy. Preview remains native AE. ISO*time is a relative proxy. */
object AutoProCapture {
    data class Evidence(val iso:Int?,val time:Long?,val scene:ProExposure.Scene?,val stable:Boolean,val aligned:Boolean,val evIndex:Int,val boost:Int?)
    data class Plan(val decision:ProExposure.Decision?,val reason:String,val boost:Int?=null,val correctionEv:Double=0.0,val changed:Boolean?=null)
    fun choose(limits:ProExposure.Limits?,supported:Boolean,disabled:Boolean,e:Evidence):Plan{
        if(disabled)return Plan(null,"Native fallback · prior sensor request failed")
        if(!supported||limits==null)return Plan(null,"Native fallback · manual sensor unavailable")
        val iso=e.iso;val time=e.time;val s=e.scene
        if(!e.stable||!e.aligned||iso==null||iso<=0||time==null||time<=0||s==null||!s.valid||
            !s.mean.isFinite()||!s.motion.isFinite()||!s.highlights.isFinite()||!s.shadows.isFinite())
            return Plan(null,"Native fallback · insufficient stable evidence")
        if(e.boost!=null&&e.boost<=0)return Plan(null,"Native fallback · invalid sensitivity boost")
        val l=limits
        if(ProExposure.manual(l,iso,time)==null)return Plan(null,"Native fallback · invalid sensor limits")
        val dim=s.mean<0.34&&s.highlights<0.015
        // Under artificial/mixed low light retain vendor shutter for flicker when motion is low.
        val moving=s.motion>=0.045
        val cap=when{
            s.motion>=0.10->8_333_333L
            moving->16_666_667L
            dim->time
            else->minOf(time,16_666_667L)
        }
        val upper=minOf(l.timeMax,l.frameMax,cap)
        if(upper<l.timeMin)return Plan(null,"Native fallback · shutter range")
        // Existing preview compensation is already in ISO*time. Do not subtract it again.
        val regional=s.regionalAdvice
        val regionalEv=if(e.evIndex==0&&!dim&&regional!=null&&regional.ev.isFinite())regional.ev.coerceIn(-.33,.20) else 0.0
        val correction=if(s.highlights>0.04&&e.evIndex>=0&&!dim)minOf(-.25,regionalEv) else regionalEv
        val target=iso.toDouble()*time*2.0.pow(correction)
        val t=if(dim&&!moving)time.coerceIn(l.timeMin,upper) else (target/l.isoMin).roundToLong().coerceIn(l.timeMin,upper)
        val requestIso=(target/t).roundToInt().coerceIn(l.isoMin,l.isoMax)
        val actual=requestIso.toDouble()*t
        if(abs(log2(actual/target))>0.20||requestIso>maxOf(iso.toLong()*2,400L))
            return Plan(null,"Native fallback · exposure/noise trade-off")
        val decision=ProExposure.manual(l,requestIso,t)?:return Plan(null,"Native fallback · invalid request")
        val changed=decision.iso!=iso||decision.timeNs!=time
        val reason=when{
            !changed->"Baseline retained · no exposure change"
            correction!=0.0&&regionalEv==correction->regional?.reason?:"Regional exposure adjustment"
            correction<0->"Highlight-priority sensor exposure"
            moving->"Motion-priority sensor exposure"
            dim->"Low-light sensor exposure · native shutter"
            else->"Low-ISO sensor exposure"
        }
        return Plan(decision.copy(reason=reason),reason,e.boost,correction,changed)
    }
    fun matched(p:Plan,modeOff:Boolean?,iso:Int?,time:Long?,frame:Long?,boost:Int?):Boolean?{
        val d=p.decision?:return null
        if(modeOff==null||iso==null||time==null||frame==null||p.boost!=null&&boost==null)return null
        if(!modeOff||iso<=0||time<=0||frame<time)return false
        return abs(iso.toDouble()/d.iso-1)<=0.10&&abs(time.toDouble()/d.timeNs-1)<=0.10&&
            abs(log2((iso.toDouble()*time)/(d.iso.toDouble()*d.timeNs)))<=0.15&&
            (p.boost==null||p.boost==boost)
    }
}
