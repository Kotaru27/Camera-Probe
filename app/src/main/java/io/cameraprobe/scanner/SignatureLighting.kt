package io.cameraprobe.scanner
import kotlin.math.roundToInt

/** Bounded coarse local luminance correction on the saved JPEG, not semantic masking. */
object SignatureLighting {
    private const val N=8
    class Accumulator(private val width:Int,private val height:Int){
        private val sum=DoubleArray(N*N);private val count=IntArray(N*N)
        init{require(width>0&&height>0)}
        fun add(x:Int,y:Int,luma:Double){
            require(x in 0 until width&&y in 0 until height&&luma.isFinite()&&luma in 0.0..1.0)
            val i=(y.toLong()*N/height).toInt()*N+(x.toLong()*N/width).toInt()
            sum[i]+=luma;count[i]++
        }
        fun finish(mean:Double,strength:Int,iso:Int?):Field?{
            if(!mean.isFinite()||mean<.34||mean>1.0||strength<=0||iso==null||iso>=800||count.any{it<2})return null
            val amount=strength.coerceIn(0,100)/100.0
            val cells=DoubleArray(N*N){i->
                val d=mean-sum[i]/count[i]
                val v=if(d>.10)(d-.10)*28 else if(d<-.10)(d+.10)*24 else 0.0
                v.coerceIn(-6.0,6.0)*amount
            }
            if(cells.all{kotlin.math.abs(it)<.5})return null
            return Field(width,height,cells)
        }
    }
    class Field internal constructor(private val width:Int,private val height:Int,private val cells:DoubleArray){
        private val x0=IntArray(width){x->(((x+.5)*N/width-.5).coerceIn(0.0,7.0)).toInt()}
        private val wx=DoubleArray(width){x->((x+.5)*N/width-.5).coerceIn(0.0,7.0)-x0[x]}
        fun row(y:Int,out:DoubleArray){
            require(y in 0 until height&&out.size==width)
            val v=((y+.5)*N/height-.5).coerceIn(0.0,7.0);val a=v.toInt();val b=minOf(a+1,7);val f=v-a
            for(x in 0 until width){val l=x0[x];val r=minOf(l+1,7);val w=wx[x];val top=cells[a*N+l]*(1-w)+cells[a*N+r]*w;val bottom=cells[b*N+l]*(1-w)+cells[b*N+r]*w;out[x]=top*(1-f)+bottom*f}
        }
    }
    fun delta(luma:Int,offset:Double):Int {
        val gate=minOf(1.0,luma/40.0,(255-luma)/48.0).coerceIn(0.0,1.0)
        return (offset.coerceIn(-6.0,6.0)*gate).roundToInt()
    }
}
