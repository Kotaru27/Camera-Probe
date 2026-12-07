package io.cameraprobe.scanner

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** One worker owns all camera objects. Every new lens/mode has a fresh controller. */
class CameraProbe(private val ctx: Context, private val id: String, private val texture: SurfaceTexture,
                  private val raw: Boolean, private val events: (String, JSONObject?) -> Unit) {
    private val thread = HandlerThread("camera-probe").apply { start() }
    private val h = Handler(thread.looper)
    private val manager = ctx.getSystemService(CameraManager::class.java)!!
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var surface: Surface? = null
    private lateinit var chars: C
    private lateinit var output: Size
    private lateinit var preview: Size
    private var last: TotalCaptureResult? = null
    private var pending: Pending? = null
    private var stopped = false
    private var failed = false
    private var opening = false
    private var onStopped: (() -> Unit)? = null
    private var ready = false
    private data class Pending(val kind:String, val start:Long, val requested:ProbePolicy.Manual?, var result:TotalCaptureResult?=null, var image:Image?=null)
    private fun emit(msg:String, obj:JSONObject?=null) = events(msg,obj)
    private fun event(kind:String,status:String,reason:String?=null) = JSONObject().put("camera_id",id).put("test",kind).put("status",status).put("reason",reason ?: JSONObject.NULL)
    @SuppressLint("MissingPermission")
    fun start() { h.post {
        if(stopped) return@post
        try {
            chars=manager.getCameraCharacteristics(id)
            val map=chars.get(C.SCALER_STREAM_CONFIGURATION_MAP) ?: error("No stream configuration")
            val format=if(raw) ImageFormat.RAW_SENSOR else ImageFormat.JPEG
            val sizes=map.getOutputSizes(format).orEmpty()
            if(sizes.isEmpty() || (raw && !Capabilities.has(chars,C.REQUEST_AVAILABLE_CAPABILITIES_RAW))) {
                emit("Output not advertised",event(if(raw) "RAW_DNG" else "JPEG","NOT_ADVERTISED")); return@post
            }
            // Diagnostic uses a bounded resolution; report all advertised sizes separately.
            output=if(raw) sizes.minBy{it.width.toLong()*it.height} else sizes.filter{it.width.toLong()*it.height<=16_000_000}.maxByOrNull{it.width.toLong()*it.height} ?: sizes.minBy{it.width.toLong()*it.height}
            require(output.width.toLong()*output.height <= 25_000_000L) { "Output exceeds diagnostic memory budget" }
            val ratio=output.width.toDouble()/output.height
            val previews=map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            preview=previews.filter{it.width<=1920 && it.height<=1080}.minWithOrNull(compareBy<Size>{abs(it.width.toDouble()/it.height-ratio)}.thenByDescending{it.width.toLong()*it.height}) ?: previews.minBy{it.width.toLong()*it.height}
            texture.setDefaultBufferSize(preview.width,preview.height)
            surface=Surface(texture)
            reader=ImageReader.newInstance(output.width,output.height,format,2).also{r -> r.setOnImageAvailableListener({src -> onImage(src)},h)}
            opening=true
            manager.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(d:CameraDevice){ opening=false; if(stopped||failed){d.close();if(stopped)finishStop();return}; device=d; configure(d) }
                override fun onDisconnected(d:CameraDevice){opening=false;d.close();if(stopped)finishStop() else fail("Camera disconnected")}
                override fun onError(d:CameraDevice,error:Int){opening=false;d.close();if(stopped)finishStop() else fail("Camera error $error")}
            },h)
            h.postDelayed({if(!ready && !stopped && !failed) fail("Camera/session open timed out")},8000)
        }catch(e:Exception){opening=false;fail("Open: ${e.javaClass.simpleName}: ${e.message}")}
    } }
    private fun configure(d:CameraDevice){
        try {
            d.createCaptureSession(listOf(surface!!,reader!!.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){
                    if(stopped||failed){s.close();return};session=s
                    try {
                        val request=d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{addTarget(surface!!)}.build()
                        s.setRepeatingRequest(request,object:CameraCaptureSession.CaptureCallback(){override fun onCaptureCompleted(s:CameraCaptureSession,q:CaptureRequest,r:TotalCaptureResult){last=r}},h)
                        ready=true
                        emit("READY ${if(raw) "RAW" else "JPEG"}",event("PREVIEW_${if(raw) "RAW" else "JPEG"}","CONFIGURED").put("preview_size",Capabilities.size(preview)).put("output_size",Capabilities.size(output)))
                    }catch(e:Exception){fail("Preview: ${e.message}")}
                }
                override fun onConfigureFailed(s:CameraCaptureSession){s.close();fail("Preview + output combination rejected")}
            },h)
        }catch(e:Exception){fail("Session: ${e.message}")}
    }
    fun capture(manual:Boolean){h.post{
        val kind=if(raw) "RAW_DNG" else if(manual) "MANUAL_ISO_SHUTTER" else "AUTO_JPEG"
        if(stopped || !ready || pending!=null){emit("Camera not ready or test busy");return@post}
        try {
            val d=device ?: error("Camera closed")
            var settings:ProbePolicy.Manual?=null
            val b=d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply{addTarget(reader!!.surface)}
            if(manual){
                val iso=chars.get(C.SENSOR_INFO_SENSITIVITY_RANGE);val exp=chars.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE);val max=chars.get(C.SENSOR_INFO_MAX_FRAME_DURATION)
                if(!Capabilities.has(chars,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)||iso==null||exp==null||max==null){emit("Test: NOT_ADVERTISED",event(kind,"NOT_ADVERTISED"));return@post}
                val min=chars.get(C.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputMinFrameDuration(if(raw) ImageFormat.RAW_SENSOR else ImageFormat.JPEG,output)
                settings=ProbePolicy.choose(iso.lower,iso.upper,exp.lower,exp.upper,max,min,last?.get(R.SENSOR_SENSITIVITY),last?.get(R.SENSOR_EXPOSURE_TIME))
                if(settings==null){emit("Test: UNTESTED",event(kind,"UNTESTED","Invalid or incompatible advertised ranges"));return@post}
                b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_OFF);b.set(Q.SENSOR_SENSITIVITY,settings.iso);b.set(Q.SENSOR_EXPOSURE_TIME,settings.exposureNs);b.set(Q.SENSOR_FRAME_DURATION,settings.frameNs)
            }
            val p=Pending(kind,SystemClock.elapsedRealtime(),settings);pending=p
            emit("Capturing $kind…")
            session!!.capture(b.build(),object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(s:CameraCaptureSession,q:CaptureRequest,r:TotalCaptureResult){if(pending===p){p.result=r;complete()}}
                override fun onCaptureFailed(s:CameraCaptureSession,q:CaptureRequest,f:CaptureFailure){if(pending===p) finish(event(kind,"FAILED","Capture failure ${f.reason}"))}
            },h)
            h.postDelayed({if(pending===p)finish(event(kind,"FAILED","Capture/image timeout"))},10000)
        }catch(e:Exception){finish(event(kind,"FAILED",e.javaClass.simpleName+": "+e.message))}
    }}
    private fun onImage(r:ImageReader){
        val im=runCatching{r.acquireNextImage()}.getOrNull() ?: return
        val p=pending
        if(p==null || p.image!=null || stopped){im.close();return}
        p.image=im;complete()
    }
    private fun complete(){
        val p=pending ?: return;val result=p.result ?: return;val im=p.image ?: return
        val o=event(p.kind,"CAPTURED").put("format",Capabilities.formatName(im.format)).put("width",im.width).put("height",im.height)
        try{
            val timestamp=result.get(R.SENSOR_TIMESTAMP)
            o.put("timestamp_match",timestamp!=null && timestamp==im.timestamp)
            require(timestamp!=null && timestamp==im.timestamp){"Image and result timestamp mismatch"}
            val iso=result.get(R.SENSOR_SENSITIVITY);val exp=result.get(R.SENSOR_EXPOSURE_TIME)
            o.put("actual_iso",iso ?: JSONObject.NULL).put("actual_exposure_ns",exp ?: JSONObject.NULL)
                .put("actual_frame_ns",result.get(R.SENSOR_FRAME_DURATION) ?: JSONObject.NULL)
                .put("actual_focus_diopters",result.get(R.LENS_FOCUS_DISTANCE) ?: JSONObject.NULL)
                .put("actual_ois_mode",result.get(R.LENS_OPTICAL_STABILIZATION_MODE) ?: JSONObject.NULL)
                .put("actual_awb_mode",result.get(R.CONTROL_AWB_MODE) ?: JSONObject.NULL)
            if(raw){
                val file=File.createTempFile("probe-", ".dng",ctx.cacheDir)
                try{ DngCreator(chars,result).use{creator->file.outputStream().use{creator.writeImage(it,im)}}
                    val header=ByteArray(4);val n=file.inputStream().use{it.read(header)}
                    val tiff=n==4 && ((header[0]==73.toByte() && header[1]==73.toByte() && header[2]==42.toByte() && header[3]==0.toByte()) || (header[0]==77.toByte() && header[1]==77.toByte() && header[2]==0.toByte() && header[3]==42.toByte()))
                    require(tiff && file.length()>4){"Invalid DNG container header"};o.put("dng_bytes",file.length()).put("dng_header_valid",true).put("status","PASS_CONTAINER_ONLY")
                }finally{file.delete()}
            }else{
                val buf=im.planes[0].buffer;val data=ByteArray(buf.remaining());buf.get(data)
                val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(data,0,data.size,opt)
                require(opt.outWidth>0 && opt.outHeight>0){"JPEG bounds decode failed"}
                o.put("jpeg_bytes",data.size).put("jpeg_bounds_valid",true).put("status","PASS_BOUNDS_ONLY")
            }
            p.requested?.let{q->val a=ProbePolicy.match(q.iso.toLong(),iso?.toLong());val b=ProbePolicy.match(q.exposureNs,exp);o.put("requested_iso",q.iso).put("requested_exposure_ns",q.exposureNs).put("requested_frame_ns",q.frameNs).put("iso_match",a).put("exposure_match",b).put("status",if(a=="MATCH"&&b=="MATCH") "PASS_METADATA" else if(a=="MISMATCH"||b=="MISMATCH") "MISMATCH" else "UNVERIFIED")}
        }catch(e:Exception){o.put("status","FAILED").put("reason",e.javaClass.simpleName+": "+e.message)}
        o.put("latency_ms",SystemClock.elapsedRealtime()-p.start);finish(o)
    }
    private fun finish(o:JSONObject){pending?.image?.close();pending=null;emit("Test: ${o.optString("status")}",o)}
    private fun fail(msg:String){if(stopped||failed)return;failed=true;ready=false;pending?.let{finish(event(it.kind,"FAILED",msg))};emit(msg,event("PREVIEW_${if(raw) "RAW" else "JPEG"}","FAILED",msg));closeObjects()}
    private fun closeObjects(){ready=false;pending?.image?.close();pending=null;runCatching{session?.close()};session=null;runCatching{device?.close()};device=null;runCatching{reader?.close()};reader=null;runCatching{surface?.release()};surface=null}
    private fun finishStop(){val callback=onStopped ?: return;onStopped=null;h.removeCallbacksAndMessages(null);thread.quitSafely();callback()}
    fun stop(callback:()->Unit={}){h.post{if(!stopped){stopped=true;onStopped=callback;closeObjects();if(!opening)finishStop() else h.postDelayed({finishStop()},10000)}}}
}
