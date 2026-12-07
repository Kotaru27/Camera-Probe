package io.cameraprobe.scanner

import android.media.Image
import kotlin.math.abs

/** Sparse luma sampling, no image retention, no ML. Frame difference is only a motion proxy. */
class SceneMeter {
    data class Reading(val bins:IntArray,val scene:ProExposure.Scene,val mean:Double,val timestamp:Long)
    private var previous:DoubleArray?=null
    private var previousTime=0L
    private var previousMean=0.0
    fun read(im:Image):Reading? {
        val p=im.planes.firstOrNull()?:return null
        val rect=im.cropRect
        if(rect.width()<16||rect.height()<12)return null
        val b=p.buffer
        val origin=b.position()
        val grid=DoubleArray(32*24)
        val bins=IntArray(64)
        var sum=0.0
        var n=0
        for(y in 0 until 24)for(x in 0 until 32){
            val sx=rect.left+(2*x+1)*rect.width()/64
            val sy=rect.top+(2*y+1)*rect.height()/48
            val index=origin+sy*p.rowStride+sx*p.pixelStride
            if(index<origin||index>=b.limit())return null
            // YUV camera range is generally video-range; this normalization is approximate.
            val v=(((b.get(index).toInt() and 255)-16)/219.0).coerceIn(0.0,1.0)
            grid[n++]=v;bins[(v*63).toInt()]++;sum+=v
        }
        val mean=sum/n
        val old=previous
        val delta=im.timestamp-previousTime
        val stable=old!=null&&delta in 1L..1_500_000_000L&&abs(mean-previousMean)<0.16
        val motion=if(stable)grid.indices.sumOf{abs((grid[it]-mean)-(old!![it]-previousMean))}/n else 0.0
        previous=grid;previousMean=mean;previousTime=im.timestamp
        return Reading(bins,ProExposure.Scene(bins.takeLast(3).sum().toDouble()/n,bins.take(4).sum().toDouble()/n,motion,stable,mean),mean,im.timestamp)
    }
}
