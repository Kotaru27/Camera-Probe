package io.cameraprobe.scanner

import kotlin.math.abs

object SubjectPolicy {
    data class Point(val x:Double,val y:Double)
    data class Box(val l:Double,val t:Double,val r:Double,val b:Double){
        val width get()=r-l
        val height get()=b-t
        val center get()=Point((l+r)/2,(t+b)/2)
        fun valid()=listOf(l,t,r,b).all{it.isFinite()}&&width>0&&height>0
        fun clamp(c:Box)=Box(l.coerceIn(c.l,c.r),t.coerceIn(c.t,c.b),r.coerceIn(c.l,c.r),b.coerceIn(c.t,c.b))
    }
    fun crop(c:Box,ratio:Double):Box{
        require(c.valid()&&ratio.isFinite()&&ratio>0)
        val w=minOf(c.width,c.height*ratio);val h=w/ratio
        return Box(c.center.x-w/2,c.center.y-h/2,c.center.x+w/2,c.center.y+h/2)
    }
    fun toSensor(x:Double,y:Double,rotation:Int,mirror:Boolean,c:Box):Point{
        val u=if(mirror)1-x.coerceIn(0.0,1.0) else x.coerceIn(0.0,1.0);val v=y.coerceIn(0.0,1.0)
        val p=when(rotation){90->Point(v,1-u);180->Point(1-u,1-v);270->Point(1-v,u);else->Point(u,v)}
        return Point(c.l+p.x*c.width,c.t+p.y*c.height)
    }
    fun toView(p:Point,rotation:Int,mirror:Boolean,c:Box):Point{
        val u=(p.x-c.l)/c.width;val v=(p.y-c.t)/c.height
        val q=when(rotation){90->Point(1-v,u);180->Point(1-u,1-v);270->Point(v,1-u);else->Point(u,v)}
        return Point(if(mirror)1-q.x else q.x,q.y)
    }
    fun tapRegion(p:Point,c:Box):Box{
        val w=c.width*0.15;val h=c.height*0.15
        val l=(p.x-w/2).coerceIn(c.l,c.r-w);val t=(p.y-h/2).coerceIn(c.t,c.b-h)
        return Box(l,t,l+w,t+h)
    }
    fun union(boxes:List<Box>,c:Box):Box?{
        val good=boxes.filter{it.valid()}.map{it.clamp(c)}.filter{it.valid()}
        if(good.isEmpty())return null
        return Box(good.minOf{it.l},good.minOf{it.t},good.maxOf{it.r},good.maxOf{it.b})
    }
    fun overlap(a:Box,b:Box):Double{
        if(!a.valid()||!b.valid())return 0.0
        val area=(minOf(a.r,b.r)-maxOf(a.l,b.l)).coerceAtLeast(0.0)*(minOf(a.b,b.b)-maxOf(a.t,b.t)).coerceAtLeast(0.0)
        return area/(a.width*a.height+b.width*b.height-area)
    }
    fun different(a:Box?,b:Box?,c:Box):Boolean{
        if(a==null||b==null)return a!=b
        return abs(a.center.x-b.center.x)>c.width*0.10||abs(a.center.y-b.center.y)>c.height*0.10||
            abs(a.width-b.width)>c.width*0.12||abs(a.height-b.height)>c.height*0.12
    }
    fun framing(b:Box?,c:Box):String{
        if(b==null)return "Keep your subject inside the frame"
        return if(b.l<c.l+c.width*0.04||b.r>c.r-c.width*0.04||b.t<c.t+c.height*0.04||b.b>c.b-c.height*0.04)
            "Allow space around your subject" else "Subject inside frame"
    }
}
class CaptureReadiness {
    private var since:Long?=null
    private var last:Long?=null
    fun reset(){since=null;last=null}
    fun evaluate(now:Long,ae:Int?,af:Int?,awb:Int?,fixed:Boolean,look:Boolean,analysis:Boolean,adjusting:Boolean,quality:String?=null):String{
        if(last?.let{now-it>500||now<it}==true)reset()
        last=now
        val pending=when{
            adjusting->"Adjusting subject"
            ae==4->"Low light · capture available"
            ae!=2&&ae!=3->"Metering light"
            quality!=null->quality
            !fixed&&af!=2&&af!=4->"Focusing"
            awb!=2&&awb!=3->"Balancing colour"
            analysis&&!look->"Selecting look"
            else->null
        }
        if(pending!=null){reset();return pending}
        val t=since?:now.also{since=it}
        return if(now-t>=450)if(analysis)"Ready to capture" else "Ready · native camera" else "Settling"
    }
}
