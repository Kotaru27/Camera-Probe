package io.cameraprobe.scanner

import kotlin.math.abs

/** Each fresh automatic exposure baseline comes from native AE, never a manual frame. */
object AutoPreviewPolicy {
    const val AE_DWELL_MS=650L
    const val MIN_HOLD_MS=850L
    const val MAX_HOLD_MS=4000L
    fun canApply(ageMs:Long,stable:Boolean,converged:Boolean)=ageMs>=AE_DWELL_MS&&stable&&converged
    fun shouldRemeter(ageMs:Long,anchor:Double?,mean:Double?,motion:Double?,valid:Boolean):Boolean{
        if(ageMs>=MAX_HOLD_MS)return true
        if(ageMs<MIN_HOLD_MS)return false
        if(!valid||mean==null||anchor==null||motion==null)return true
        return abs(mean-anchor)>0.18||motion>0.16
    }
    fun matches(d:ProExposure.Decision,iso:Int?,time:Long?):Boolean?{
        if(iso==null||time==null)return null
        return ProbePolicy.match(d.iso.toLong(),iso.toLong())=="MATCH"&&ProbePolicy.match(d.timeNs,time)=="MATCH"
    }
    fun strength(s:CinemaColor.Stats)=when{
        s.mean<0.33->45
        s.highlights>0.035||(s.shadows>0.16&&s.highlights>0.008)->55
        s.foliage+s.blue>0.26->65
        else->60
    }
}
