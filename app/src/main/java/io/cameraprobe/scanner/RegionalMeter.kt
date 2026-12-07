package io.cameraprobe.scanner

import kotlin.math.abs

/** Coarse spatial luminance evidence, not semantic segmentation or a calibrated focus metric. */
object RegionalMeter {
    data class Stats(val p05:Double,val p50:Double,val p95:Double,val p99:Double,
        val center:Double,val surround:Double,val nearWhite:Double,val clipped:Double,
        val centerEdges:Double,val surroundEdges:Double)
    data class Advice(val ev:Double,val reason:String)
    fun analyze(grid:DoubleArray):Stats?{
        if(grid.size!=768||grid.any{!it.isFinite()||it !in 0.0..1.0})return null
        val sorted=grid.sortedArray()
        fun percentile(p:Double)=sorted[((sorted.lastIndex)*p).toInt()]
        var c=0.0;var s=0.0;var cn=0;var sn=0
        var ce=0.0;var se=0.0;var cen=0;var sen=0
        for(y in 0 until 24)for(x in 0 until 32){
            val i=y*32+x;val v=grid[i];val central=x in 8..23&&y in 6..17
            if(central){c+=v;cn++}else{s+=v;sn++}
            if(x<31&&y<23){
                val edge=(abs(v-grid[i+1])+abs(v-grid[i+32]))/2
                if(central){ce+=edge;cen++}else{se+=edge;sen++}
            }
        }
        return Stats(percentile(.05),percentile(.50),percentile(.95),percentile(.99),c/cn,s/sn,
            grid.count{it>=.90}/768.0,grid.count{it>=.97}/768.0,ce/cen,se/sen)
    }
    fun advice(s:Stats):Advice{
        val contrast=s.p95-s.p05
        val backlit=s.center<=.32&&s.surround-s.center>=.22
        // A bright tail with meaningful tonal range, not a uniformly white wall.
        if(contrast>=.35&&s.p95>=.94&&s.nearWhite>=.10)
            return Advice(if(backlit)-.20 else -.33,"Regional highlight protection")
        // Only lift a dark central region when the bright tail has headroom.
        if(backlit&&contrast>=.30&&s.p95<=.86&&s.clipped<=.005)
            return Advice(.20,"Central-region exposure support")
        return Advice(0.0,"Regional exposure balanced or ambiguous")
    }
    /** Require agreement across adjacent frames, independent of orientation and semantic identity. */
    fun confirmed(current:Stats?,previous:Stats?,stable:Boolean):Advice?{
        if(!stable||current==null||previous==null)return null
        val a=advice(current);val b=advice(previous)
        return a.takeIf{a==b&&abs(current.center-previous.center)<=.06&&abs(current.surround-previous.surround)<=.06}
    }
}
