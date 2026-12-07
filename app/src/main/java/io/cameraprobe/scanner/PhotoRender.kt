package io.cameraprobe.scanner

import kotlin.math.abs
import kotlin.math.roundToInt

/** Single-frame, encoded-sRGB JPEG finishing. No reconstructed RAW data. */
object PhotoRender {
    const val VERSION="2"
    data class Plan(val shadowLift:Int,val shoulder:Int,val localContrast:Int,val detail:Int,val noise:Int,val spatial:Boolean)
    fun plan(s:CinemaColor.Stats,iso:Int?,strength:Int,profile:String,spatial:Boolean=true):Plan{
        val amount=strength.coerceIn(0,100)/100.0
        val low=iso!=null&&iso>=800
        val dark=s.mean<0.34
        val creative=profile in SignatureColor.profiles
        val shadow=((if(dark)12 else if(creative){if(s.shadows>0.16)6 else 2} else if(s.shadows>0.16)9 else 4)*amount).roundToInt()
        val shoulder=((if(s.highlights>0.025)10 else 4)*amount).roundToInt()
        val local=((if(dark||low||iso==null||profile=="Portrait")6 else if(creative)24 else 15)*amount).roundToInt()
        val detail=((if(dark||low||iso==null||profile=="Portrait")0 else if(creative)12 else 10)*amount).roundToInt()
        val noise=((if(iso==null)0 else if(iso>=1600)65 else if(iso>=800)42 else 0)*amount).roundToInt()
        return Plan(shadow,shoulder,if(spatial)local else 0,if(spatial)detail else 0,if(spatial)noise else 0,spatial)
    }
    fun tone(p:Plan):IntArray{
        val s=p.shadowLift.coerceIn(0,16);val h=p.shoulder.coerceIn(0,16)
        val xs=intArrayOf(0,24,64,128,192,232,255)
        val ys=intArrayOf(0,24+s,64+s,128+s/3,192-h,232-h/2,255)
        var j=1
        return IntArray(256){x->
            while(x>xs[j])j++
            ys[j-1]+((ys[j]-ys[j-1])*(x-xs[j-1])+(xs[j]-xs[j-1])/2)/(xs[j]-xs[j-1])
        }
    }
    fun luma(p:Int)=(54*((p ushr 16) and 255)+183*((p ushr 8) and 255)+19*(p and 255)+128) ushr 8
    /** Equal channel offset preserves RGB differences and respects gamut. */
    fun shift(p:Int,delta:Int):Int{
        val r=(p ushr 16) and 255;val g=(p ushr 8) and 255;val b=p and 255
        val d=delta.coerceIn(-minOf(r,g,b),255-maxOf(r,g,b))
        return (p and 0xff000000.toInt()) or ((r+d) shl 16) or ((g+d) shl 8) or (b+d)
    }
    private fun spread(c:Int,a:Int,b:Int,d:Int,e:Int)=maxOf(maxOf(abs(a-c),abs(b-c)),maxOf(abs(d-c),abs(e-c)))
    private fun smoothDelta(c:Int,a:Int,b:Int,d:Int,e:Int,noise:Int,detail:Int):Int{
        val gradient=spread(c,a,b,d,e);val diff=(a+b+d+e+2)/4-c
        if(noise>0&&gradient<=12)return (diff*noise/100).coerceIn(-4,4)
        if(detail>0&&gradient in 5..28)return (-diff*detail/100).coerceIn(-3,3)
        return 0
    }
    private fun localDelta(c:Int,a:Int,b:Int,d:Int,e:Int,strength:Int):Int{
        if(spread(c,a,b,d,e)>42)return 0
        return ((c-(a+b+d+e+2)/4)*strength/100).coerceIn(-4,4)
    }
    /** Ring-buffer rows are read before overwriting their destination. No second full-size bitmap. */
    fun render(width:Int,height:Int,plan:Plan,read:(Int,IntArray)->Unit,write:(Int,IntArray)->Unit,lut:CinemaColor.Lut,lighting:SignatureLighting.Field?=null){
        require(width>0&&height>0&&width.toLong()*height<=16_000_000L)
        val tone=tone(plan);val output=IntArray(width)
        if(!plan.spatial||plan.localContrast==0&&plan.detail==0&&plan.noise==0&&lighting==null){
            for(y in 0 until height){read(y,output);for(x in output.indices){val p=output[x];val v=luma(p);output[x]=lut.apply(shift(p,tone[v]-v))};write(y,output)}
            return
        }
        val radius=(minOf(width,height)/300).coerceIn(2,12);val count=2*radius+1
        val rows=Array(count){IntArray(width)};val luminance=Array(count){IntArray(width)}
        val localRow=if(lighting!=null)DoubleArray(width)else null
        var loaded=-1
        fun row(y:Int)=luminance[y.coerceIn(0,height-1)%count]
        for(y in 0 until height){
            val until=minOf(height-1,y+radius)
            while(loaded<until){
                loaded++;val slot=loaded%count
                read(loaded,rows[slot])
                for(x in 0 until width)luminance[slot][x]=luma(rows[slot][x])
            }
            if(localRow!=null)lighting?.row(y,localRow)
            val center=row(y);val upper=row(y-1);val lower=row(y+1)
            val farUpper=row(y-radius);val farLower=row(y+radius);val src=rows[y%count]
            for(x in 0 until width){
                val c=center[x]
                val fine=smoothDelta(c,center[maxOf(0,x-1)],center[minOf(width-1,x+1)],upper[x],lower[x],plan.noise,plan.detail)
                val coarse=localDelta(c,center[maxOf(0,x-radius)],center[minOf(width-1,x+radius)],farUpper[x],farLower[x],plan.localContrast)
                val light=if(localRow!=null)SignatureLighting.delta(c,localRow[x])else 0
                val adjusted=if(c==0||c==255)c else (c+fine+coarse+light).coerceIn(0,255)
                output[x]=lut.apply(shift(src[x],tone[adjusted]-c))
            }
            write(y,output)
        }
    }
}
