package io.cameraprobe.scanner
import android.media.Image
import kotlin.math.abs

/** Bounded luma/chroma samples. Approximate YUV conversion; no retained source frames. */
class SceneMeter {
    data class Reading(val bins:IntArray,val scene:ProExposure.Scene,val mean:Double,val timestamp:Long,val stats:CinemaColor.Stats?,val sample:IntArray?,val signature:DoubleArray)
    private var previous:DoubleArray?=null
    private var previousTime=0L
    private var previousRegions:RegionalMeter.Stats?=null
    private var previousMean=0.0
    private var smoothedMotion=0.0
    private fun sample(p:Image.Plane,x:Int,y:Int):Int?{
        val b=p.buffer;val at=b.position()+y*p.rowStride+x*p.pixelStride
        return if(at>=b.position()&&at<b.limit())b.get(at).toInt() and 255 else null
    }
    fun read(im:Image):Reading?{
        val planes=im.planes;val p=planes.firstOrNull()?:return null
        val rect=im.cropRect
        if(rect.width()<16||rect.height()<12)return null
        val grid=DoubleArray(768);val bins=IntArray(64);var sum=0.0;var n=0
        for(y in 0 until 24)for(x in 0 until 32){
            val sx=rect.left+(2*x+1)*rect.width()/64;val sy=rect.top+(2*y+1)*rect.height()/48
            val v=(((sample(p,sx,sy)?:return null)-16)/219.0).coerceIn(0.0,1.0)
            grid[n++]=v;bins[(v*63).toInt()]++;sum+=v
        }
        val mean=sum/n;val old=previous;val delta=im.timestamp-previousTime
        val stable=old!=null&&delta in 1L..1_500_000_000L&&abs(mean-previousMean)<0.16
        val motion=if(stable)grid.indices.sumOf{abs((grid[it]-mean)-(old!![it]-previousMean))}/n else 0.0
        smoothedMotion=if(stable)0.65*smoothedMotion+0.35*motion else 0.0
        val regions=RegionalMeter.analyze(grid)
        val regionalAdvice=RegionalMeter.confirmed(regions,previousRegions,stable&&abs(mean-previousMean)<=0.06)
        previousRegions=regions
        previous=grid;previousMean=mean;previousTime=im.timestamp
        var pixels:IntArray?=null;var stats:CinemaColor.Stats?=null
        if(planes.size>=3){
            val rgb=IntArray(96*72);var valid=true
            var lum=0.0;var dark=0;var high=0;var green=0;var blue=0
            for(y in 0 until 72)for(x in 0 until 96){
                val sx=rect.left+(2*x+1)*rect.width()/192;val sy=rect.top+(2*y+1)*rect.height()/144
                val yy=sample(p,sx,sy);val u=sample(planes[1],sx/2,sy/2);val v=sample(planes[2],sx/2,sy/2)
                if(yy==null||u==null||v==null){valid=false;continue}
                val l=1.164*(yy-16);val cb=u-128;val cr=v-128
                val r=(l+1.596*cr).toInt().coerceIn(0,255);val g=(l-0.392*cb-0.813*cr).toInt().coerceIn(0,255);val b=(l+2.017*cb).toInt().coerceIn(0,255)
                rgb[y*96+x]=0xff000000.toInt() or (r shl 16) or (g shl 8) or b
                val z=(0.2126*r+0.7152*g+0.0722*b)/255
                lum+=z;if(z<0.12)dark++;if(z>0.96)high++;if(g>r+15&&g>b+12)green++;if(b>r+20&&b>g+8)blue++
            }
            if(valid){val count=rgb.size.toDouble();stats=CinemaColor.Stats(lum/count,dark/count,high/count,green/count,blue/count);pixels=rgb}
        }
        return Reading(bins,ProExposure.Scene(bins.takeLast(3).sum().toDouble()/n,bins.take(4).sum().toDouble()/n,maxOf(motion,smoothedMotion),stable,mean,regions,regionalAdvice),mean,im.timestamp,stats,pixels,AutoPreviewPolicy.signature(grid))
    }
}
