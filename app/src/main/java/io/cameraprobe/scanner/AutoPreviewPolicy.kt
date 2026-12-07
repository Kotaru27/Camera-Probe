package io.cameraprobe.scanner

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Native AE owns the sensor. A scene-level decision is held, not recomputed every frame. */
class AutoPreviewPolicy {
    data class Look(val profile:String,val strength:Int,val dim:Boolean)
    data class Observation(val now:Long,val stats:CinemaColor.Stats,val signature:DoubleArray,val exposureEv:Double,val converged:Boolean)
    data class Decision(val look:Look,val compensation:Int,val sceneChange:Boolean)
    private data class Baseline(val signature:DoubleArray,val exposureEv:Double,val stats:CinemaColor.Stats)
    private var anchor:Baseline?=null
    private var filtered:CinemaColor.Stats?=null
    private var filteredEv:Double?=null
    private var signature:DoubleArray?=null
    private var votes=0
    private var warm=0
    private var lastTime=Long.MIN_VALUE
    private var heldSince=0L
    private var settleUntil=0L
    private var rebase=false
    var decision:Decision?=null
        private set

    /** Called only after an actual request change, so its own exposure transient cannot trigger a new look. */
    fun compensationChanged(now:Long){
        settleUntil=now+2200L;rebase=true;warm=0;votes=0
        filtered=null;filteredEv=null;signature=null
    }
    fun observe(o:Observation,step:Double,min:Int,max:Int):Decision?{
        val s=o.stats
        if(!o.converged||!o.exposureEv.isFinite()||o.signature.size!=12||o.signature.any{!it.isFinite()}||
            listOf(s.mean,s.shadows,s.highlights,s.foliage,s.blue).any{!it.isFinite()||it !in 0.0..1.0}){
            votes=0;warm=0;return null
        }
        if(o.now<settleUntil)return null
        if(lastTime!=Long.MIN_VALUE && o.now-lastTime<150)return null
        if(lastTime!=Long.MIN_VALUE && o.now-lastTime>1500){
            filtered=null;filteredEv=null;signature=null;warm=0;votes=0
        }
        lastTime=o.now
        val old=filtered
        fun blend(a:Double,b:Double)=0.75*a+0.25*b
        val f=if(old==null)s else CinemaColor.Stats(blend(old.mean,s.mean),blend(old.shadows,s.shadows),blend(old.highlights,s.highlights),blend(old.foliage,s.foliage),blend(old.blue,s.blue))
        val ev=filteredEv?.let{blend(it,o.exposureEv)}?:o.exposureEv
        val sig=signature?.let{a->DoubleArray(12){blend(a[it],o.signature[it])}}?:o.signature.copyOf()
        filtered=f;filteredEv=ev;signature=sig
        warm=(warm+1).coerceAtMost(6)
        if(warm<6)return null
        val a=anchor
        if(rebase){anchor=Baseline(sig.copyOf(),ev,f);rebase=false;votes=0;return null}
        if(a!=null){
            val structural=sqrt(sig.indices.sumOf{val d=sig[it]-a.signature[it];d*d}/12.0)
            val chroma=abs(f.foliage-a.stats.foliage)+abs(f.blue-a.stats.blue)
            val lighting=abs(ev-a.exposureEv)
            val changed=structural>0.38||chroma>0.22||lighting>1.2
            votes=if(changed)(votes+1).coerceAtMost(6) else 0
            if(votes<6||o.now-heldSince<3000L)return null
        }
        anchor=Baseline(sig.copyOf(),ev,f);votes=0;heldSince=o.now
        val look=chooseLook(f)
        val comp=compensation(f,ev,step,min,max)
        val next=Decision(look,comp,a!=null)
        val previous=decision
        decision=next
        return if(previous!=null&&previous.look==next.look&&previous.compensation==next.compensation)null else next
    }
    companion object{
        fun exposureEv(iso:Int?,time:Long?):Double?{
            if(iso==null||time==null||iso<=0||time<=0)return null
            return log2(iso.toDouble()*time/1e9)
        }
        fun chooseLook(s:CinemaColor.Stats):Look{
            val p=when{
                s.mean<0.30->"Natural"
                s.highlights>0.045||(s.shadows>0.20&&s.highlights>0.014)->"Film"
                s.foliage>0.22||s.foliage+s.blue>0.26->"Landscape"
                else->"Cinematic"
            }
            return Look(p,when(p){"Natural"->45;"Film"->80;"Landscape"->85;else->85},s.mean<0.30)
        }
        /** Conservative one-time bias per stable scene, quantized to advertised AE steps. */
        fun compensation(s:CinemaColor.Stats,ev:Double,step:Double,min:Int,max:Int):Int{
            if(!step.isFinite()||step<=0||min>0||max<0||!ev.isFinite())return 0
            val target=when{
                s.mean<0.30&&s.shadows>0.20&&s.highlights<0.005&&ev>4.0->0.33
                s.mean>0.62&&s.highlights>0.10->-0.33
                else->0.0
            }
            val bounded=(0.5/step).toInt().coerceAtLeast(0)
            return (target/step).roundToInt().coerceIn(maxOf(min,-bounded),minOf(max,bounded))
        }
        /** 4x3 low-frequency luminance structure, normalized against global brightness. */
        fun signature(grid:DoubleArray):DoubleArray{
            require(grid.size==768)
            val mean=grid.average()
            val scale=maxOf(0.12,sqrt(grid.sumOf{(it-mean)*(it-mean)}/grid.size))
            return DoubleArray(12){i->
                var sum=0.0
                for(y in (i/4*8) until (i/4*8+8))for(x in (i%4*8) until (i%4*8+8))sum+=grid[y*32+x]
                (sum/64.0-mean)/scale
            }
        }
    }
}
