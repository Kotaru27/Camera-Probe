package io.cameraprobe.scanner

/** Advisory only: scene change is a motion proxy, not a measured blur or focus distance. */
object CaptureQuality {
    fun hint(fixed:Boolean,af:Int?,lensMoving:Boolean?,focus:Float?,nearLimit:Float?,exposureNs:Long?,motion:Double?):String? {
        if(lensMoving==true)return "Focusing"
        val near=focus!=null&&nearLimit!=null&&focus.isFinite()&&nearLimit.isFinite()&&nearLimit>0f&&focus>=0.90f*nearLimit
        if(!fixed&&near&&(af==5||af==6||af==1||af==3))return "Try moving a little farther away"
        if(exposureNs!=null&&exposureNs>0){
            if(motion!=null&&motion.isFinite()&&motion>=0.045&&exposureNs>=12_000_000L)return "Hold steady · motion detected"
            if(exposureNs>=50_000_000L)return "Low light · hold steady"
        }
        return null
    }
    // Face rectangles alone cannot distinguish people from statues, pictures or other face-like objects.
    fun faceLook()=AutoPreviewPolicy.Look("Natural",45,false)
}
