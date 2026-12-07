package io.cameraprobe.scanner

/** Immutable preview transform identity; preview and JPEG use the same LUT and tone constructors. */
object PreviewGrade {
    data class Key(val look:String,val strength:Int,val dim:Boolean,val shadow:Int,val shoulder:Int)
    fun key(look:String,strength:Int,dim:Boolean,stats:CinemaColor.Stats,iso:Int?):Key{
        val p=PhotoRender.plan(stats,iso,strength,look,false)
        return Key(look,strength,dim,p.shadowLift,p.shoulder)
    }
    fun cube(k:Key)=CinemaColor.Lut(k.look,k.strength,k.dim).atlas()
    fun tone(k:Key)=PhotoRender.tone(PhotoRender.Plan(k.shadow,k.shoulder,0,0,0,false))
    fun apply(pixel:Int,k:Key,lut:CinemaColor.Lut,tone:IntArray):Int{
        val y=PhotoRender.luma(pixel)
        return lut.apply(PhotoRender.shift(pixel,tone[y]-y))
    }
    /** Stop grading immediately at severe thermal status; recover after a cool dwell. */
    class ThermalGate {
        private var blocked=false
        private var coolSince:Long?=null
        fun allow(now:Long,status:Int):Boolean{
            if(status>=3){blocked=true;coolSince=null}
            else if(blocked){
                if(status<=1){val start=coolSince?:now.also{coolSince=it};if(now-start>=10000){blocked=false;coolSince=null}}
                else coolSince=null
            }
            return !blocked
        }
    }
}
