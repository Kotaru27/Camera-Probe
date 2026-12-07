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
                  private val raw: Boolean, private val events: (String, JSONObject?) -> Unit, private val analysis: Boolean = false) {
    private val thread = HandlerThread("camera-probe").apply { start() }
    private val h = Handler(thread.looper)
    private val manager = ctx.getSystemService(CameraManager::class.java)!!
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var analysisReader: ImageReader? = null
    private var analysisFrames = 0L
    private val analysisTimestamps = LinkedHashSet<Long>()
    private var analysisSize: Size? = null
    private var burst: Burst? = null
    private data class Burst(val start: Long, val results: MutableSet<Long> = mutableSetOf(), val images: MutableMap<Long, Boolean> = mutableMapOf())
    private fun sessionKind() = if (raw) "PREVIEW_RAW" else if (analysis) "PREVIEW_YUV_JPEG" else "PREVIEW_JPEG"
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
    private data class Pending(val kind:String, val start:Long, val requested:ProbePolicy.Manual?, var result:TotalCaptureResult?=null, var image:Image?=null, val check: ControlCheck?=null, val startAnalysis: Long=0)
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
                emit("Output not advertised",event(sessionKind(),"NOT_ADVERTISED")); return@post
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
            if (analysis) {
                val yuv = map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().filter { it.width <= 1280 && it.height <= 720 }.minByOrNull { abs(it.width.toLong()*it.height-307200L) }
                if (yuv == null) { fail("No bounded YUV analysis size"); return@post }
                analysisSize=yuv
                analysisReader=ImageReader.newInstance(yuv.width,yuv.height,ImageFormat.YUV_420_888,2).also { r ->
                    r.setOnImageAvailableListener({ src ->
                        runCatching { src.acquireLatestImage() }.getOrNull()?.use { im ->
                            if (im.planes[0].buffer.hasRemaining()) {
                                analysisFrames++
                                analysisTimestamps.add(im.timestamp)
                                if(analysisTimestamps.size>64) analysisTimestamps.remove(analysisTimestamps.first())
                                complete()
                            }
                        }
                    },h)
                }
            }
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
            d.createCaptureSession(listOfNotNull(surface!!,reader!!.surface,analysisReader?.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){
                    if(stopped||failed){s.close();return};session=s
                    try {
                        val request=d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{addTarget(surface!!);analysisReader?.let{addTarget(it.surface)}}.build()
                        s.setRepeatingRequest(request,object:CameraCaptureSession.CaptureCallback(){override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){last=r}},h)
                        ready=true
                        emit("READY ${if(raw) "RAW" else "JPEG"}",event(sessionKind(),"CONFIGURED").put("preview_size",Capabilities.size(preview)).put("output_size",Capabilities.size(output)).put("analysis_size",Capabilities.size(analysisSize)))
                    }catch(e:Exception){fail("Preview: ${e.message}")}
                }
                override fun onConfigureFailed(s:CameraCaptureSession){s.close();fail("Preview + output combination rejected")}
            },h)
        }catch(e:Exception){fail("Session: ${e.message}")}
    }
    fun capture(manual:Boolean, test:String?=null, sample:Int=0){h.post{
        val kind=test ?: if(raw) "RAW_DNG" else if(manual) "MANUAL_ISO_SHUTTER" else "AUTO_JPEG"
        if(stopped || !ready || pending!=null || burst!=null){emit("Test: UNTESTED",event(kind,"UNTESTED","Camera not ready or test busy"));return@post}
        try {
            val d=device ?: error("Camera closed")
            if(kind=="BURST_3"){captureBurst();return@post}
            var settings:ProbePolicy.Manual?=null
            val b=d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply{addTarget(reader!!.surface);if(analysis){addTarget(surface!!);analysisReader?.let{addTarget(it.surface)}}}
            if(manual){
                val iso=chars.get(C.SENSOR_INFO_SENSITIVITY_RANGE);val exp=chars.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE);val max=chars.get(C.SENSOR_INFO_MAX_FRAME_DURATION)
                if(!Capabilities.has(chars,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)||iso==null||exp==null||max==null){emit("Test: NOT_ADVERTISED",event(kind,"NOT_ADVERTISED"));return@post}
                val min=chars.get(C.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputMinFrameDuration(if(raw) ImageFormat.RAW_SENSOR else ImageFormat.JPEG,output)
                settings=ProbePolicy.choose(iso.lower,iso.upper,exp.lower,exp.upper,max,min,last?.get(R.SENSOR_SENSITIVITY),last?.get(R.SENSOR_EXPOSURE_TIME))
                if(sample in 1..3){
                    val candidate=longArrayOf(4_000_000L,8_333_333L,16_666_667L)[sample-1]
                    val lo=exp.lower;val hi=minOf(exp.upper,max)
                    if(hi>=lo && min<=max){
                        val t=candidate.coerceIn(lo,hi)
                        val sensitivity=intArrayOf(100,400,800)[sample-1].coerceIn(iso.lower,iso.upper)
                        settings=ProbePolicy.Manual(sensitivity,t,maxOf(t,min))
                    }
                }
                if(settings==null){emit("Test: UNTESTED",event(kind,"UNTESTED","Invalid or incompatible advertised ranges"));return@post}
                b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_OFF);b.set(Q.SENSOR_SENSITIVITY,settings.iso);b.set(Q.SENSOR_EXPOSURE_TIME,settings.exposureNs);b.set(Q.SENSOR_FRAME_DURATION,settings.frameNs)
            }
            val check=ControlCheck.create(kind,chars,last)
            if(ControlCheck.isControl(kind)&&check==null){emit("Test: NOT_ADVERTISED",event(kind,"NOT_ADVERTISED","Required public control/mode or baseline absent"));return@post}
            check?.apply(b)
            val p=Pending(kind,SystemClock.elapsedRealtime(),settings,check=check,startAnalysis=analysisFrames);pending=p
            emit("Capturing $kind…")
            session!!.capture(b.build(),object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){if(pending===p){p.result=r;complete()}}
                override fun onCaptureFailed(s:CameraCaptureSession,q:Q,f:CaptureFailure){if(pending===p) finish(event(kind,"FAILED","Capture failure ${f.reason}"))}
            },h)
            h.postDelayed({if(pending===p){
                if(analysis && p.image!=null && p.result!=null) complete(true)
                else {finish(event(kind,"FAILED","Capture/image timeout"));fail("Capture timed out; reopen required")}
            }},10000)
        }catch(e:Exception){finish(event(kind,"FAILED",e.javaClass.simpleName+": "+e.message))}
    }}
    private fun onImage(r:ImageReader){
        val im=runCatching{r.acquireNextImage()}.getOrNull() ?: return
        val group=burst
        if(group!=null){
            im.use { image ->
                group.images[image.timestamp]=runCatching{jpegBounds(image)}.getOrDefault(false)
            }
            completeBurst(group);return
        }
        val p=pending
        if(p==null || p.image!=null || stopped){im.close();return}
        p.image=im;complete()
    }
    private fun complete(analysisTimeout:Boolean=false){
        val p=pending ?: return;val result=p.result ?: return;val im=p.image ?: return
        val stamp=result.get(R.SENSOR_TIMESTAMP)
        if(analysis && stamp!=null && stamp !in analysisTimestamps && !analysisTimeout) return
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
            if(analysis){
                val matched=stamp!=null && stamp in analysisTimestamps
                o.put("yuv_frames_since_request",analysisFrames-p.startAnalysis).put("yuv_capture_timestamp_match",matched)
                    .put("status",if(matched && analysisFrames>p.startAnalysis) "PASS_STREAMS" else "UNVERIFIED")
            }
            p.check?.verify(result,o)
            p.requested?.let{q->val a=ProbePolicy.match(q.iso.toLong(),iso?.toLong());val b=ProbePolicy.match(q.exposureNs,exp);o.put("requested_iso",q.iso).put("requested_exposure_ns",q.exposureNs).put("requested_frame_ns",q.frameNs).put("iso_match",a).put("exposure_match",b).put("status",if(a=="MATCH"&&b=="MATCH") "PASS_METADATA" else if(a=="MISMATCH"||b=="MISMATCH") "MISMATCH" else "UNVERIFIED")}
        }catch(e:Exception){o.put("status","FAILED").put("reason",e.javaClass.simpleName+": "+e.message)}
        o.put("latency_ms",SystemClock.elapsedRealtime()-p.start);finish(o)
    }
    private fun jpegBounds(im:Image):Boolean {
        val b=im.planes[0].buffer;val data=ByteArray(b.remaining());b.get(data)
        val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,opt)
        return opt.outWidth>0 && opt.outHeight>0
    }
    private fun captureBurst(){
        val kind="BURST_3"
        if(raw || analysis || !Capabilities.has(chars,C.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE)){
            emit("Test: NOT_ADVERTISED",event(kind,"NOT_ADVERTISED"));return
        }
        val group=Burst(SystemClock.elapsedRealtime());burst=group
        try{
            val request=device!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply{addTarget(reader!!.surface)}.build()
            emit("Capturing BURST_3…")
            session!!.captureBurst(List(3){request},object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){
                    if(burst===group){r.get(R.SENSOR_TIMESTAMP)?.let{group.results.add(it)};completeBurst(group)}
                }
                override fun onCaptureFailed(s:CameraCaptureSession,q:Q,f:CaptureFailure){
                    if(burst===group){finishBurst(group,"FAILED","Burst request failed");fail("Burst failed; reopen required")}
                }
            },h)
            h.postDelayed({if(burst===group){finishBurst(group,"FAILED","Burst timed out");fail("Burst timed out; reopen required")}},12000)
        }catch(e:Exception){finishBurst(group,"FAILED",e.message);fail("Burst submission failed; reopen required")}
    }
    private fun completeBurst(group:Burst){
        if(burst!==group)return
        if(group.results.size>=3 && group.images.size>=3){
            val ok=group.results.all{group.images[it]==true}
            finishBurst(group,if(ok)"PASS_BURST_BOUNDS" else "MISMATCH",null)
        }
    }
    private fun finishBurst(group:Burst,status:String,reason:String?){
        if(burst!==group)return
        burst=null
        finish(event("BURST_3",status,reason).put("requested_frames",3).put("result_frames",group.results.size)
            .put("image_frames",group.images.size).put("matched_valid_frames",group.results.count{group.images[it]==true})
            .put("latency_ms",SystemClock.elapsedRealtime()-group.start))
    }
    private fun finish(o:JSONObject){pending?.image?.close();pending=null;emit("Test: ${o.optString("status")}",o)}
    private fun fail(msg:String){if(stopped||failed)return;failed=true;ready=false;pending?.let{finish(event(it.kind,"FAILED",msg))};emit(msg,event(sessionKind(),"FAILED",msg));closeObjects()}
    private fun closeObjects(){ready=false;burst=null;runCatching{analysisReader?.close()};analysisReader=null;pending?.image?.close();pending=null;runCatching{session?.close()};session=null;runCatching{device?.close()};device=null;runCatching{reader?.close()};reader=null;runCatching{surface?.release()};surface=null}
    private fun finishStop(){val callback=onStopped ?: return;onStopped=null;h.removeCallbacksAndMessages(null);thread.quitSafely();callback()}
    fun stop(callback:()->Unit={}){h.post{if(!stopped){stopped=true;onStopped=callback;closeObjects();if(!opening)finishStop() else h.postDelayed({finishStop()},10000)}}}
}
