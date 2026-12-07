package io.cameraprobe.scanner

import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.util.Rational
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** Public controls only. Metadata agreement is not optical or colorimetric proof. */
class ControlCheck private constructor(
    private val configure:(Q.Builder)->Unit,
    private val compare:(TotalCaptureResult,JSONObject)->String
) {
    fun apply(b:Q.Builder)=configure(b)
    fun verify(r:TotalCaptureResult,o:JSONObject){o.put("status",compare(r,o))}
    companion object {
        private fun status(ok:Boolean?)=when(ok){true->"PASS_CONTROL_METADATA";false->"MISMATCH";null->"UNVERIFIED"}
        private fun vec(v:RggbChannelVector)=listOf(v.red,v.greenEven,v.greenOdd,v.blue)
        private fun <T> C.key(k:Q.Key<T>)=availableCaptureRequestKeys.orEmpty().contains(k)
        fun isControl(kind:String)=kind in listOf("OIS_ON","FOCUS_INFINITY","FOCUS_NEAR","MANUAL_WB","TONE_CURVE")
        fun create(kind:String,c:C,last:TotalCaptureResult?):ControlCheck?=when(kind){
            "OIS_ON"->if(!c.key(Q.LENS_OPTICAL_STABILIZATION_MODE)||c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(Q.LENS_OPTICAL_STABILIZATION_MODE_ON)!=true)null else
                ControlCheck({b->b.set(Q.LENS_OPTICAL_STABILIZATION_MODE,Q.LENS_OPTICAL_STABILIZATION_MODE_ON)}, {r,o->
                    val actual=r.get(R.LENS_OPTICAL_STABILIZATION_MODE)
                    o.put("requested_ois_mode",1).put("actual_ois_mode",actual?:JSONObject.NULL)
                    status(actual?.let{it==Q.LENS_OPTICAL_STABILIZATION_MODE_ON})
                })
            "FOCUS_INFINITY","FOCUS_NEAR"->{
                val max=c.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?:0f
                if(max<=0f||!c.key(Q.LENS_FOCUS_DISTANCE)||!c.key(Q.CONTROL_AF_MODE)||c.get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(Q.CONTROL_AF_MODE_OFF)!=true)null
                else {
                    val target=if(kind=="FOCUS_INFINITY")0f else max*0.65f
                    ControlCheck({b->b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_OFF);b.set(Q.LENS_FOCUS_DISTANCE,target)}, {r,o->
                        val actual=r.get(R.LENS_FOCUS_DISTANCE);val af=r.get(R.CONTROL_AF_MODE)
                        o.put("requested_focus_diopters",target).put("actual_focus_diopters",actual?:JSONObject.NULL)
                            .put("actual_af_mode",af?:JSONObject.NULL).put("lens_state",r.get(R.LENS_STATE)?:JSONObject.NULL)
                        status(if(actual==null||af==null)null else abs(actual-target)<=maxOf(0.15f,max*0.05f)&&af==Q.CONTROL_AF_MODE_OFF)
                    })
                }
            }
            "MANUAL_WB"->{
                val g=last?.get(R.COLOR_CORRECTION_GAINS)
                val matrix=last?.get(R.COLOR_CORRECTION_TRANSFORM)
                if(!Capabilities.has(c,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)||g==null||matrix==null||
                    c.get(C.CONTROL_AWB_AVAILABLE_MODES)?.contains(Q.CONTROL_AWB_MODE_OFF)!=true||
                    !c.key(Q.CONTROL_AWB_MODE)||!c.key(Q.COLOR_CORRECTION_MODE)||!c.key(Q.COLOR_CORRECTION_GAINS)||!c.key(Q.COLOR_CORRECTION_TRANSFORM))null
                else {
                    val target=RggbChannelVector((g.red*1.12f).coerceIn(1f,4f),g.greenEven.coerceIn(1f,4f),g.greenOdd.coerceIn(1f,4f),(g.blue*0.9f).coerceIn(1f,4f))
                    ControlCheck({b->b.set(Q.CONTROL_AWB_MODE,Q.CONTROL_AWB_MODE_OFF);b.set(Q.COLOR_CORRECTION_MODE,Q.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX);b.set(Q.COLOR_CORRECTION_GAINS,target);b.set(Q.COLOR_CORRECTION_TRANSFORM,matrix)}, {r,o->
                        val actual=r.get(R.COLOR_CORRECTION_GAINS);val mode=r.get(R.COLOR_CORRECTION_MODE);val awb=r.get(R.CONTROL_AWB_MODE)
                        val actualMatrix=r.get(R.COLOR_CORRECTION_TRANSFORM)
                        val matrixOk=actualMatrix?.let{m->(0..2).all{col->(0..2).all{row->abs(m.getElement(col,row).toDouble()-matrix.getElement(col,row).toDouble())<=0.03}}}
                        o.put("requested_gains",JSONArray(vec(target))).put("actual_gains",actual?.let{JSONArray(vec(it))}?:JSONObject.NULL)
                            .put("actual_awb_mode",awb?:JSONObject.NULL).put("actual_color_correction_mode",mode?:JSONObject.NULL).put("matrix_match",matrixOk?:JSONObject.NULL)
                        status(if(actual==null||mode==null||awb==null||matrixOk==null)null else vec(actual).zip(vec(target)).all{(a,b)->abs(a-b)<=0.1f}&&matrixOk&&mode==Q.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX&&awb==Q.CONTROL_AWB_MODE_OFF)
                    })
                }
            }
            "TONE_CURVE"->if(!c.key(Q.TONEMAP_MODE)||!c.key(Q.TONEMAP_CURVE)||c.get(C.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.contains(Q.TONEMAP_MODE_CONTRAST_CURVE)!=true||(c.get(C.TONEMAP_MAX_CURVE_POINTS)?:0)<3)null else {
                val points=floatArrayOf(0f,0f,0.5f,0.42f,1f,1f)
                val curve=TonemapCurve(points,points,points)
                ControlCheck({b->b.set(Q.TONEMAP_MODE,Q.TONEMAP_MODE_CONTRAST_CURVE);b.set(Q.TONEMAP_CURVE,curve)}, {r,o->
                    val mode=r.get(R.TONEMAP_MODE);val actual=r.get(R.TONEMAP_CURVE)
                    val mid=actual?.let{a->(0..2).map{channel->
                        val count=a.getPointCount(channel)
                        var y=Float.NaN
                        for(i in 1 until count){
                            val p=a.getPoint(channel,i-1);val q=a.getPoint(channel,i)
                            if(p.x<=0.5f&&q.x>=0.5f&&q.x>p.x){y=p.y+(q.y-p.y)*(0.5f-p.x)/(q.x-p.x);break}
                        };y
                    }}
                    o.put("requested_midpoint",0.42).put("actual_tonemap_mode",mode?:JSONObject.NULL)
                        .put("actual_midpoints",mid?.let{JSONArray(it.map{v->if(v.isFinite())v else JSONObject.NULL})}?:JSONObject.NULL)
                    status(if(mode==null||mid==null||mid.any{!it.isFinite()})null else mode==Q.TONEMAP_MODE_CONTRAST_CURVE&&mid.all{abs(it-0.42f)<=0.06f})
                })
            }
            else->null
        }
    }
}
