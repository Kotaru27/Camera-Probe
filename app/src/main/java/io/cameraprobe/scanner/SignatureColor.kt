package io.cameraprobe.scanner

import kotlin.math.*

/** Original, display-referred sRGB creative looks. Linear-light luminance, neutral axis preserved. */
object SignatureColor {
    val profiles=setOf("Cinematic","Landscape","Film","Moody")
    private val xs=doubleArrayOf(0.0,.125,.25,.5,.75,.9,1.0)
    private val cinema=doubleArrayOf(0.0,.085,.175,.475,.775,.915,1.0)
    private val landscape=doubleArrayOf(0.0,.09,.185,.49,.785,.92,1.0)
    private val film=doubleArrayOf(0.0,.10,.205,.485,.74,.885,1.0)
    private val moody=doubleArrayOf(0.0,.065,.165,.465,.735,.90,1.0)
    private fun decode(x:Double)=if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)
    private fun encode(x:Double)=if(x<=.0031308)12.92*x else 1.055*x.pow(1.0/2.4)-.055
    private fun smooth(a:Double,b:Double,x:Double):Double {val t=((x-a)/(b-a)).coerceIn(0.0,1.0);return t*t*(3-2*t)}
    private fun curve(x:Double,p:String,dim:Boolean):Double {
        val ys=when(p){"Landscape"->landscape;"Film"->film;"Moody"->moody;else->cinema}
        val j=(1..6).firstOrNull{x<=xs[it]}?:6
        fun slope(i:Int):Double {
            if(i==0)return (ys[1]-ys[0])/(xs[1]-xs[0])
            if(i==6)return (ys[6]-ys[5])/(xs[6]-xs[5])
            val a=(ys[i]-ys[i-1])/(xs[i]-xs[i-1]);val b=(ys[i+1]-ys[i])/(xs[i+1]-xs[i])
            return 2*a*b/(a+b)
        }
        val h=xs[j]-xs[j-1];val t=((x-xs[j-1])/h).coerceIn(0.0,1.0);val t2=t*t;val t3=t2*t
        val v=(2*t3-3*t2+1)*ys[j-1]+(t3-2*t2+t)*h*slope(j-1)+(-2*t3+3*t2)*ys[j]+(t3-t2)*h*slope(j)
        return (if(dim)x+(v-x)*.45 else v).coerceIn(0.0,1.0)
    }
    fun look(r:Double,g:Double,b:Double,p:String,dim:Boolean,strength:Double):Int {
        val lr=decode(r);val lg=decode(g);val lb=decode(b)
        val y=.2126*lr+.7152*lg+.0722*lb
        val l=encode(y).coerceIn(0.0,1.0);val target=decode(curve(l,p,dim));val scale=if(y>1e-9)target/y else 1.0
        val chroma=maxOf(r,g,b)-minOf(r,g,b)
        val chromaGate=smooth(.015,.17,chroma)
        val green=smooth(.015,.20,g-b)*smooth(-.045,.13,g-r)*chromaGate
        val blue=smooth(.015,.18,b-r)*smooth(-.035,.12,b-g)*chromaGate
        // Warm-colour guard is hue-based, not a person or skin detector.
        val warm=smooth(.015,.18,r-b)*smooth(-.035,.12,r-g)*chromaGate
        val effect=if(dim).45 else 1.0
        val sat=1+effect*(when(p){"Landscape"->.06;"Film"->-.12;"Moody"->-.17;else->-.07}-.40*green+.12*blue)*(1-.75*warm)
        // Luminance-preserving hue changes in linear light, scaled by local luminance.
        val shadow=(1-smooth(.18,.62,l))*smooth(.015,.15,l)*chromaGate*(1-warm)
        val high=smooth(.35,.78,l)*(1-smooth(.87,1.0,l))*chromaGate
        val hueR=effect*(.24*green-.32*blue-.22*shadow+.060*high*warm)
        val hueG=effect*(.025*green+.17*blue+.055*shadow)
        val hueB=effect*(-.27*green-.06*blue+.21*shadow-.075*high*warm)
        val bias=.2126*hueR+.7152*hueG+.0722*hueB
        val d=doubleArrayOf((lr*scale-target)*sat+target*(hueR-bias),(lg*scale-target)*sat+target*(hueG-bias),(lb*scale-target)*sat+target*(hueB-bias))
        var factor=1.0
        for(v in d){if(v>0)factor=minOf(factor,(1-target)/v)else if(v<0)factor=minOf(factor,-target/v)}
        fun out(x:Double,i:Int)=((x+(encode((target+d[i]*factor).coerceIn(0.0,1.0))-x)*strength.coerceIn(0.0,1.0)).coerceIn(0.0,1.0)*255+.5).toInt()
        return (out(r,0) shl 16) or (out(g,1) shl 8) or out(b,2)
    }
}
