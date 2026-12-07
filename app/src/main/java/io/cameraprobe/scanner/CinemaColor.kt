package io.cameraprobe.scanner
import kotlin.math.*

/** Original looks in encoded sRGB, with linear-light luminance and gamut compression.
 * 17^3 RGB grid, tetrahedral sampling; no external LUT assets.
 */
object CinemaColor {
    const val VERSION="5"
    val profiles=listOf("Off","Auto","Natural","Cinematic","Film","Moody","Landscape","Monochrome","Portrait")
    data class Stats(val mean:Double,val shadows:Double,val highlights:Double,val foliage:Double,val blue:Double)
    fun select(s:Stats)=AutoPreviewPolicy.chooseLook(s).profile
    private fun clamp(x:Double)=x.coerceIn(0.0,1.0)
    private fun decode(x:Double)=if(x<=0.04045)x/12.92 else ((x+0.055)/1.055).pow(2.4)
    private fun encode(x:Double)=if(x<=0.0031308)12.92*x else 1.055*x.pow(1.0/2.4)-0.055
    private fun channel(x:Double)=(clamp(x)*255+0.5).toInt()
    private fun pack(r:Double,g:Double,b:Double)=(channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    private fun curve(x:Double,p:String,dim:Boolean):Double{
        val ys=when(p){
            "Portrait"->doubleArrayOf(0.0,0.13,0.265,0.52,0.75,0.90,1.0)
            "Film"->doubleArrayOf(0.0,0.14,0.29,0.53,0.74,0.89,1.0)
            "Moody"->doubleArrayOf(0.0,0.065,0.19,0.45,0.69,0.88,1.0)
            "Cinematic"->doubleArrayOf(0.0,0.125,0.26,0.51,0.745,0.89,1.0)
            "Landscape"->doubleArrayOf(0.0,0.12,0.255,0.515,0.755,0.90,1.0)
            "Monochrome"->doubleArrayOf(0.0,0.09,0.23,0.50,0.77,0.92,1.0)
            else->if(dim)doubleArrayOf(0.0,0.14,0.285,0.535,0.76,0.91,1.0)else doubleArrayOf(0.0,0.125,0.25,0.5,0.75,0.9,1.0)
        }
        val xs=doubleArrayOf(0.0,0.125,0.25,0.5,0.75,0.9,1.0)
        val j=(1..6).firstOrNull{x<=xs[it]}?:6
        return ys[j-1]+(ys[j]-ys[j-1])*((x-xs[j-1])/(xs[j]-xs[j-1]))
    }
    private fun look(r:Double,g:Double,b:Double,p:String,dim:Boolean,strength:Double):Int{
        if(p in SignatureColor.profiles)return SignatureColor.look(r,g,b,p,dim,strength)
        val lr=decode(r);val lg=decode(g);val lb=decode(b)
        val y=0.2126*lr+0.7152*lg+0.0722*lb
        val l=clamp(encode(y));val target=decode(clamp(curve(l,p,dim)))
        val scale=if(y>1e-8)target/y else 1.0
        val baseSat=when(p){"Portrait"->0.98;"Film"->0.86;"Cinematic"->0.94;"Moody"->0.82;"Landscape"->1.08;"Monochrome"->0.0;else->1.0}
        // Hue-selective saturation without changing the neutral axis or portrait profile.
        val green=(g-maxOf(r,b)).coerceIn(0.0,0.5)*2
        val blue=(b-maxOf(r,g)).coerceIn(0.0,0.5)*2
        val sat=baseSat*when(p){"Landscape"->1+0.12*green+0.08*blue;"Cinematic"->1-0.10*green+0.08*blue;else->1.0}
        val w=minOf(1.0,(maxOf(r,g,b)-minOf(r,g,b))*3)*sin(Math.PI*l)
        val cool=if(p=="Cinematic")0.032*(1-l)*w else if(p=="Moody")0.018*(1-l)*w else 0.0
        val warm=if(p=="Film"||p=="Cinematic")0.023*l*w else 0.0
        val d=doubleArrayOf((lr*scale-target)*sat+warm-cool,(lg*scale-target)*sat+cool*0.45,(lb*scale-target)*sat+cool-warm)
        var factor=1.0
        for(v in d){if(v>0)factor=minOf(factor,(1-target)/v)else if(v<0)factor=minOf(factor,-target/v)}
        val out=DoubleArray(3){clamp(encode(clamp(target+d[it]*factor)))}
        return pack(r+(out[0]-r)*strength,g+(out[1]-g)*strength,b+(out[2]-b)*strength)
    }
    class Lut(profile:String,percent:Int,dim:Boolean){
        private val size=17
        private val table=IntArray(size*size*size)
        private val base=IntArray(256){minOf(15,it*16/255)}
        private val weight=IntArray(256){((it*16/255.0-base[it])*256+0.5).toInt().coerceIn(0,256)}
        private val identity=profile=="Off"||percent<=0
        init{
            require(profile in profiles&&profile!="Auto")
            if(!identity)for(r in 0..16)for(g in 0..16)for(b in 0..16)table[(r*size+g)*size+b]=look(r/16.0,g/16.0,b/16.0,profile,dim,percent.coerceIn(0,100)/100.0)
        }
        /** Row r, column g*17+b: exact CPU lattice values, opaque ARGB. */
        fun atlas():IntArray=IntArray(table.size){i->
            if(!identity)table[i] or 0xff000000.toInt()
            else pack((i/289)/16.0,((i/17)%17)/16.0,(i%17)/16.0) or 0xff000000.toInt()
        }
        fun apply(pixel:Int):Int{
            if(identity)return pixel or 0xff000000.toInt()
            val r=(pixel shr 16) and 255;val g=(pixel shr 8) and 255;val b=pixel and 255
            val k=(base[r]*size+base[g])*size+base[b]
            val wr=weight[r];val wg=weight[g];val wb=weight[b]
            // Sort fractional coordinates without allocations. The selected tetrahedron
            // contains the neutral diagonal; equal RGB fractions interpolate only its ends.
            val rs=size*size;val gs=size;val bs=1
            val first:Int;val second:Int;val third:Int
            val hi:Int;val mid:Int;val lo:Int
            if(wr>=wg){
                if(wg>=wb){first=rs;second=gs;third=bs;hi=wr;mid=wg;lo=wb}
                else if(wr>=wb){first=rs;second=bs;third=gs;hi=wr;mid=wb;lo=wg}
                else{first=bs;second=rs;third=gs;hi=wb;mid=wr;lo=wg}
            }else{
                if(wr>=wb){first=gs;second=rs;third=bs;hi=wg;mid=wr;lo=wb}
                else if(wg>=wb){first=gs;second=bs;third=rs;hi=wg;mid=wb;lo=wr}
                else{first=bs;second=gs;third=rs;hi=wb;mid=wg;lo=wr}
            }
            val a=table[k];val c=table[k+first];val d=table[k+first+second];val e=table[k+first+second+third]
            var out=0xff000000.toInt()
            for(channel in 0..2){
                val shift=16-channel*8
                val v=(((a shr shift) and 255)*(256-hi)+((c shr shift) and 255)*(hi-mid)+((d shr shift) and 255)*(mid-lo)+((e shr shift) and 255)*lo+128) shr 8
                out=out or (v shl shift)
            }
            return out
        }
    }
}
