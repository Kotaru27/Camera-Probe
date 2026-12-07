package io.cameraprobe.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/** One worker owns camera resources; only copied JPEG bytes reach the storage executor. */
class ProCameraEngine(context:Context,private val listener:Listener) {
    interface Listener {
        fun configured(info:Info)
        fun metering(data:Metering)
        fun state(message:String,ready:Boolean)
        fun saved(message:String,uri:Uri?)
    }
    data class Info(val id:String,val front:Boolean,val sensor:Int,val preview:Size,val output:Size,
                    val limits:ProExposure.Limits?,val focusMax:Float,val wbModes:IntArray,val ois:Boolean,val analysis:Boolean)
    data class Settings(val mode:String="Adaptive",val iso:Int=100,val timeNs:Long=8_333_333L,val ev:Double=0.0,
                        val focus:Float?=null,val wb:Int=Q.CONTROL_AWB_MODE_AUTO,val ois:Boolean=true,val look:String="Auto",val strength:Int=65)
    data class Metering(val iso:Int?,val exposure:Long?,val focus:Float?,val scene:SceneMeter.Reading?,val planned:ProExposure.Decision?,val aeState:Int?,val phase:String,val focusState:Int?,val wbState:Int?,val oisState:Int?,val look:String,val strength:Int,val lookPixels:IntArray?)
    private data class Target(val id:String,val texture:SurfaceTexture,val analysis:Boolean=true)
    private data class Shot(val start:Long,val choice:ProExposure.Decision?,val settings:Settings,val cameraId:String,val meter:ProExposure.Scene?,var result:TotalCaptureResult?=null,var jpeg:ByteArray?=null,var timestamp:Long?=null)
    private val ctx=context.applicationContext
    private val manager=ctx.getSystemService(CameraManager::class.java)!!
    private val worker=HandlerThread("pro-camera").apply{start()}
    private val h=Handler(worker.looper)
    private val main=Handler(Looper.getMainLooper())
    private val storage=Executors.newSingleThreadExecutor()
    private var desired:Target?=null
    private var current:Target?=null
    private var device:CameraDevice?=null
    private var opening=false
    private var closing=false
    private var destroyed=false
    private var session:CameraCaptureSession?=null
    private var jpegReader:ImageReader?=null
    private var yuvReader:ImageReader?=null
    private var surface:Surface?=null
    private var info:Info?=null
    private var chars:C?=null
    private var settings=Settings()
    private var last:TotalCaptureResult?=null
    private var lastAt=0L
    private var scene:SceneMeter.Reading?=null
    private var sceneAt=0L
    private var meter=SceneMeter()
    private var frameAt=0L
    private var notifyAt=0L
    private var ready=false
    private var shot:Shot?=null
    private var saving=false
    private var manualRejected=false
    private var activePlan:ProExposure.Decision?=null
    private var phaseSince=0L
    private var anchorMean:Double?=null
    private var confirmedFrames=0
    private var mismatchFrames=0
    private var lookName="Natural"
    private var lookStrength=45
    private var lookSince=0L
    private var lookCandidate=""
    private var lookVotes=0
    private var lookLut:CinemaColor.Lut?=null
    private var lookDim=false
    private var lastLookFrame=0L
    private var lookPixels:IntArray?=null
    private var previewEpoch=0L
    private val rejectedIds=mutableSetOf<String>()
    private val stoppedCallbacks=mutableListOf<()->Unit>()
    fun ids():List<String> = runCatching{manager.cameraIdList.toList()}.getOrDefault(emptyList())
    fun label(id:String):String = runCatching{when(manager.getCameraCharacteristics(id).get(C.LENS_FACING)){C.LENS_FACING_BACK->"Rear";C.LENS_FACING_FRONT->"Front";else->"Camera"}}.getOrDefault("Camera")+" · "+id
    private fun state(s:String,r:Boolean)=main.post{listener.state(s,r)}
    fun open(id:String,texture:SurfaceTexture){h.post{
        if(destroyed)return@post
        desired=Target(id,texture)
        if(current==desired&&(opening||ready)&&!closing){
            if(ready){info?.let{i->main.post{listener.configured(i)}};state("Ready",shot==null&&!saving)}
            return@post
        }
        closeCurrent()
        pump()
    }}
    fun stop(after:()->Unit={}){h.post{desired=null;stoppedCallbacks.add(after);closeCurrent();pump()}}
    fun destroy(){h.post{destroyed=true;desired=null;closeCurrent();pump();storage.shutdown()}}
    private fun closeReaders(){
        ready=false;shot=null;last=null;scene=null;lastAt=0L;sceneAt=0L;activePlan=null;confirmedFrames=0;mismatchFrames=0;lookPixels=null;lookLut=null;lookName="Natural";lookStrength=45;lookSince=0;lookVotes=0;lookCandidate="";lastLookFrame=0;phaseSince=0;anchorMean=null;previewEpoch++
        runCatching{session?.close()};session=null
        runCatching{jpegReader?.close()};jpegReader=null
        runCatching{yuvReader?.close()};yuvReader=null
        runCatching{surface?.release()};surface=null
        info=null;chars=null
    }
    private fun closeCurrent(){
        closeReaders()
        if(device!=null&&!closing){closing=true;device?.close()}
        if(!opening&&!closing)current=null
    }
    @SuppressLint("MissingPermission")
    private fun pump(){
        if(opening||closing)return
        if(device!=null){if(desired==current)return;closeCurrent();return}
        current=null
        val callbacks=stoppedCallbacks.toList();stoppedCallbacks.clear()
        callbacks.forEach{main.post{it()}}
        if(destroyed){worker.quitSafely();return}
        val t=desired?:return
        if(ctx.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){desired=null;state("Camera permission required",false);return}
        current=t;opening=true;manualRejected=t.id in rejectedIds
        state("Opening camera…",false)
        try{
            manager.openCamera(t.id,object:CameraDevice.StateCallback(){
                override fun onOpened(d:CameraDevice){
                    opening=false;device=d
                    if(desired!=t||destroyed){closeCurrent();pump();return}
                    configure(d,t)
                }
                override fun onDisconnected(d:CameraDevice){device=d;opening=false;if(desired==t)desired=null;state("Camera disconnected. Reopen to retry.",false);closeCurrent()}
                override fun onError(d:CameraDevice,error:Int){device=d;opening=false;if(desired==t)desired=null;state("Camera error "+error+". Reopen to retry.",false);closeCurrent()}
                override fun onClosed(d:CameraDevice){if(device===d){device=null;closing=false;current=null;pump()}}
            },h)
        }catch(e:Exception){opening=false;current=null;desired=null;state("Open failed: "+e.javaClass.simpleName,false);pump()}
    }
    private fun reject(t:Target,reason:String){
        if(desired==t){desired=if(t.analysis)t.copy(analysis=false) else null}
        state(if(t.analysis)"Analysis unavailable; trying preview + JPEG" else "Session failed: "+reason,false)
        closeCurrent();pump()
    }
    private fun configure(d:CameraDevice,t:Target){
        try{
            val c=manager.getCameraCharacteristics(t.id);chars=c
            val map=c.get(C.SCALER_STREAM_CONFIGURATION_MAP)?:error("No stream map")
            val jpeg=map.getOutputSizes(ImageFormat.JPEG).orEmpty().filter{it.width.toLong()*it.height<=16_000_000L}
                .maxByOrNull{it.width.toLong()*it.height}?:error("No bounded JPEG output")
            val ratio=jpeg.width.toDouble()/jpeg.height
            val preview=map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
                .filter{it.width<=1920&&it.height<=1080}
                .minWithOrNull(compareBy<Size>{abs(it.width.toDouble()/it.height-ratio)}.thenByDescending{it.width.toLong()*it.height})?:error("No bounded preview")
            t.texture.setDefaultBufferSize(preview.width,preview.height);surface=Surface(t.texture)
            jpegReader=ImageReader.newInstance(jpeg.width,jpeg.height,ImageFormat.JPEG,2).also{r->r.setOnImageAvailableListener({readJpeg(it)},h)}
            if(t.analysis){
                val yuv=map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().filter{it.width<=1280&&it.height<=720}
                    .minByOrNull{abs(it.width.toLong()*it.height-307200L)}?:error("No analysis output")
                meter=SceneMeter();frameAt=0L
                yuvReader=ImageReader.newInstance(yuv.width,yuv.height,ImageFormat.YUV_420_888,2).also{r->r.setOnImageAvailableListener({source->
                    runCatching{source.acquireLatestImage()}.getOrNull()?.use{im->
                        val now=SystemClock.elapsedRealtime()
                        if(now-frameAt>=180){frameAt=now;runCatching{meter.read(im)}.getOrNull()?.let{scene=it;sceneAt=now;updateLook(it,now)}}
                    }
                },h)}
            }
            val iso=c.get(C.SENSOR_INFO_SENSITIVITY_RANGE);val exp=c.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE);val max=c.get(C.SENSOR_INFO_MAX_FRAME_DURATION)
            val limits=if(iso!=null&&exp!=null&&max!=null&&Capabilities.has(c,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)){
                val minFrame=maxOf(33_333_333L,map.getOutputMinFrameDuration(SurfaceTexture::class.java,preview),map.getOutputMinFrameDuration(ImageFormat.JPEG,jpeg))
                ProExposure.Limits(iso.lower,iso.upper,exp.lower,minOf(exp.upper,1_000_000_000L),max,minFrame).takeIf{ProExposure.manual(it,iso.lower,exp.lower)!=null}
            }else null
            val focus=if(c.get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(Q.CONTROL_AF_MODE_OFF)==true&&c.availableCaptureRequestKeys.orEmpty().contains(Q.LENS_FOCUS_DISTANCE))c.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?:0f else 0f
            val i=Info(t.id,c.get(C.LENS_FACING)==C.LENS_FACING_FRONT,c.get(C.SENSOR_ORIENTATION)?:0,preview,jpeg,limits,focus,c.get(C.CONTROL_AWB_AVAILABLE_MODES)?:intArrayOf(Q.CONTROL_AWB_MODE_AUTO),c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(Q.LENS_OPTICAL_STABILIZATION_MODE_ON)==true,t.analysis)
            info=i
            settings=settings.copy(mode=if(limits==null)"Auto" else "Adaptive",iso=limits?.let{settings.iso.coerceIn(it.isoMin,it.isoMax)}?:settings.iso,
                timeNs=limits?.let{settings.timeNs.coerceIn(it.timeMin,it.timeMax)}?:settings.timeNs,focus=null,wb=Q.CONTROL_AWB_MODE_AUTO)
            d.createCaptureSession(listOfNotNull(surface,jpegReader?.surface,yuvReader?.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){
                    if(desired!=t||device!==d||closing){s.close();return}
                    session=s
                    try{repeatPreview();ready=true;main.post{listener.configured(i)};state(if(t.analysis)"Ready · live analysis" else "Ready · automatic fallback",!saving)}
                    catch(e:Exception){reject(t,e.message?:"Preview request")}
                }
                override fun onConfigureFailed(s:CameraCaptureSession){s.close();if(desired==t&&device===d&&!closing)reject(t,"Stream combination rejected")}
            },h)
        }catch(e:Exception){reject(t,e.message?:e.javaClass.simpleName)}
    }
    private fun controls(b:Q.Builder,preview:Boolean){
        val i=info?:return;val c=chars?:return
        val af=(c.get(C.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf())
        val focus=settings.focus
        if(focus!=null&&i.focusMax>0f){b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_OFF);b.set(Q.LENS_FOCUS_DISTANCE,focus.coerceIn(0f,i.focusMax))}
        else if(af.contains(Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE))b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        else if(af.contains(Q.CONTROL_AF_MODE_AUTO))b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_AUTO)
        if(i.wbModes.contains(settings.wb)&&settings.wb!=Q.CONTROL_AWB_MODE_OFF)b.set(Q.CONTROL_AWB_MODE,settings.wb)
        if(i.ois&&settings.ois)b.set(Q.LENS_OPTICAL_STABILIZATION_MODE,Q.LENS_OPTICAL_STABILIZATION_MODE_ON)
        else if(c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(Q.LENS_OPTICAL_STABILIZATION_MODE_OFF)==true)b.set(Q.LENS_OPTICAL_STABILIZATION_MODE,Q.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        val range=c.get(C.CONTROL_AE_COMPENSATION_RANGE);val step=c.get(C.CONTROL_AE_COMPENSATION_STEP)?.toDouble()
        if(range!=null&&step!=null&&step>0){
            val ev=if(settings.mode=="Adaptive"&&!manualRejected&&i.analysis&&preview)0.0 else if(settings.mode=="Manual")0.0 else settings.ev
            b.set(Q.CONTROL_AE_EXPOSURE_COMPENSATION,(ev/step).roundToInt().coerceIn(range.lower,range.upper))
        }
    }
    private fun updateLook(read:SceneMeter.Reading,now:Long){
        val stats=read.stats?:return
        val next=CinemaColor.select(stats)
        if(next==lookCandidate)lookVotes=(lookVotes+1).coerceAtMost(3) else {lookCandidate=next;lookVotes=1}
        val dim=stats.mean<0.33
        if(lookLut==null||(lookVotes>=3&&now-lookSince>=1200&&(next!=lookName||dim!=lookDim))){
            lookName=next;lookStrength=AutoPreviewPolicy.strength(stats);lookDim=dim
            lookLut=CinemaColor.Lut(lookName,lookStrength,lookDim);lookSince=now
        }
        if(now-lastLookFrame>=350){
            val source=read.sample?:return
            val lut=lookLut?:return
            lookPixels=IntArray(source.size){lut.apply(source[it])};lastLookFrame=now
        }
    }
    private fun repeatPreview(plan:ProExposure.Decision?=null){
        activePlan=plan;phaseSince=SystemClock.elapsedRealtime();anchorMean=scene?.mean;confirmedFrames=0;mismatchFrames=0
        val epoch=++previewEpoch
        val b=device!!.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        b.addTarget(surface!!);yuvReader?.let{b.addTarget(it.surface)}
        controls(b,true)
        if(plan==null)b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_ON)
        else{
            b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_OFF)
            b.set(Q.CONTROL_AE_EXPOSURE_COMPENSATION,0)
            b.set(Q.SENSOR_SENSITIVITY,plan.iso);b.set(Q.SENSOR_EXPOSURE_TIME,plan.timeNs);b.set(Q.SENSOR_FRAME_DURATION,plan.frameNs)
        }
        session!!.setRepeatingRequest(b.build(),object:CameraCaptureSession.CaptureCallback(){
            override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){
                if(session!==s||epoch!=previewEpoch)return
                val now=SystemClock.elapsedRealtime();last=r;lastAt=now
                val current=activePlan
                if(current!=null){
                    val match=AutoPreviewPolicy.matches(current,r.get(R.SENSOR_SENSITIVITY),r.get(R.SENSOR_EXPOSURE_TIME))
                    if(match==true){confirmedFrames++;mismatchFrames=0}
                    else if(now-phaseSince>450){mismatchFrames++;confirmedFrames=0}
                }
                if(now-notifyAt>=220){
                    notifyAt=now
                    val phase=when{manualRejected->"Native AE fallback";current==null->"Automatic metering";confirmedFrames>=2->"Auto Pro · applied";else->"Applying sensor settings"}
                    val m=Metering(r.get(R.SENSOR_SENSITIVITY),r.get(R.SENSOR_EXPOSURE_TIME),r.get(R.LENS_FOCUS_DISTANCE),scene?.takeIf{now-sceneAt<900},current,r.get(R.CONTROL_AE_STATE),phase,r.get(R.CONTROL_AF_STATE),r.get(R.CONTROL_AWB_STATE),r.get(R.LENS_OPTICAL_STABILIZATION_MODE),if(lookLut==null)"Auto" else lookName,lookStrength,lookPixels?.takeIf{now-lastLookFrame<900})
                    main.post{listener.metering(m)}
                }
                if(!ready||shot!=null||saving||info?.limits==null)return
                val read=scene?.takeIf{now-sceneAt<800}
                if(current!=null){
                    if(mismatchFrames>=3){manualRejected=true;info?.id?.let{rejectedIds.add(it)};switchPreview(null)}
                    else if(AutoPreviewPolicy.shouldRemeter(now-phaseSince,anchorMean,read?.mean,read?.scene?.motion,read?.scene?.valid==true))switchPreview(null)
                }else if(!manualRejected&&AutoPreviewPolicy.canApply(now-phaseSince,read?.scene?.valid==true,isConverged(r))){
                    decision()?.let{switchPreview(it)}
                }
            }
        },h)
    }
    private fun isConverged(r:TotalCaptureResult):Boolean{
        val ae=r.get(R.CONTROL_AE_STATE)
        return ae==R.CONTROL_AE_STATE_CONVERGED||ae==R.CONTROL_AE_STATE_LOCKED
    }
    private fun switchPreview(plan:ProExposure.Decision?){
        try{repeatPreview(plan)}
        catch(e:Exception){
            manualRejected=true;info?.id?.let{rejectedIds.add(it)}
            try{repeatPreview(null)}catch(f:Exception){ready=false;state("Preview rejected · reopen camera",false)}
        }
    }
    fun update(s:Settings){h.post{
        val old=settings;settings=s
        if(ready&&shot==null&&(old.focus!=s.focus||old.wb!=s.wb||old.ois!=s.ois||old.ev!=s.ev||old.mode!=s.mode)){
            try{repeatPreview()}catch(e:Exception){state("Control update rejected; reopen camera",false);ready=false}
        }
    }}
    private fun decision():ProExposure.Decision?{
        val l=info?.limits?:return null
        if(settings.mode=="Manual")return ProExposure.manual(l,settings.iso,settings.timeNs)
        if(settings.mode!="Adaptive"||manualRejected)return null
        activePlan?.let{return it.takeIf{confirmedFrames>=2}}
        val r=last?:return null;val read=scene?:return null
        val now=SystemClock.elapsedRealtime()
        if(now-lastAt>800||now-sceneAt>800||lastAt==0L||sceneAt==0L)return null
        if(!isConverged(r))return null
        return ProExposure.choose(l,r.get(R.SENSOR_SENSITIVITY)?:return null,r.get(R.SENSOR_EXPOSURE_TIME)?:return null,read.scene,settings.ev)
    }
    fun capture(deviceDegrees:Int){h.post{
        if(!ready||shot!=null||saving){state("Camera busy or unavailable",false);return@post}
        val i=info?:return@post
        val choice=decision()
        if(settings.mode=="Manual"&&choice==null){state("Manual sensor control unavailable",true);return@post}
        val frozen=if(lookLut!=null&&SystemClock.elapsedRealtime()-lastLookFrame<900)settings.copy(look=lookName,strength=lookStrength) else settings.copy(look="Auto",strength=45)
        val p=Shot(SystemClock.elapsedRealtime(),choice,frozen,i.id,scene?.takeIf{SystemClock.elapsedRealtime()-sceneAt<800}?.scene);shot=p
        state("Capturing…",false)
        try{
            val b=device!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(jpegReader!!.surface);controls(b,false)
            b.set(Q.JPEG_QUALITY,95.toByte())
            // Ask the HAL for high-quality still noise reduction when supported.
            val c=chars
            if(c!=null&&c.availableCaptureRequestKeys.orEmpty().contains(Q.NOISE_REDUCTION_MODE)&&c.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.contains(Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)==true){
                b.set(Q.NOISE_REDUCTION_MODE,Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            }
            b.set(Q.JPEG_ORIENTATION,(i.sensor+(if(i.front)-deviceDegrees else deviceDegrees)+360)%360)
            if(choice!=null){
                b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_OFF)
                b.set(Q.CONTROL_AE_EXPOSURE_COMPENSATION,0)
                b.set(Q.SENSOR_SENSITIVITY,choice.iso);b.set(Q.SENSOR_EXPOSURE_TIME,choice.timeNs);b.set(Q.SENSOR_FRAME_DURATION,choice.frameNs)
            }else b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_ON)
            session!!.capture(b.build(),object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){if(shot===p){p.result=r;complete(p)}}
                override fun onCaptureFailed(s:CameraCaptureSession,q:Q,f:CaptureFailure){if(shot===p)captureFailed(p,"Capture rejected")}
            },h)
            h.postDelayed({if(shot===p)captureFailed(p,"Capture timed out")},8000)
        }catch(e:Exception){captureFailed(p,"Request failed: "+e.javaClass.simpleName)}
    }}
    private fun captureFailed(p:Shot,reason:String){
        if(shot!==p)return
        shot=null
        if(p.choice!=null){manualRejected=true;current?.id?.let{rejectedIds.add(it)}}
        val t=desired
        state(reason+" · reopening",false)
        closeCurrent();if(t!=null)desired=t;pump()
    }
    private fun readJpeg(r:ImageReader){
        runCatching{r.acquireNextImage()}.getOrNull()?.use{im->
            val p=shot?:return@use
            if(p.jpeg!=null)return@use
            try{val buffer=im.planes[0].buffer;val bytes=ByteArray(buffer.remaining());buffer.get(bytes);p.jpeg=bytes;p.timestamp=im.timestamp;complete(p)}
            catch(e:Exception){captureFailed(p,"JPEG read failed")}
        }
    }
    private fun complete(p:Shot){
        val r=p.result?:return;val bytes=p.jpeg?:return
        if(shot!==p)return
        if(r.get(R.SENSOR_TIMESTAMP)!=p.timestamp){captureFailed(p,"Image timestamp mismatch");return}
        shot=null;saving=true
        val iso=r.get(R.SENSOR_SENSITIVITY);val time=r.get(R.SENSOR_EXPOSURE_TIME)
        val previewEvidence=confirmedFrames
        val matched=p.choice?.let{ProbePolicy.match(it.iso.toLong(),iso?.toLong())=="MATCH"&&ProbePolicy.match(it.timeNs,time)=="MATCH"}
        if(matched==false){manualRejected=true;current?.id?.let{rejectedIds.add(it)};switchPreview(null)}
        val detail="ISO "+(iso?:"?")+" · "+(time?.let{String.format(java.util.Locale.US,"%.2f ms",it/1e6)}?:"?")+
            if(p.choice==null)" · Auto AE" else if(matched==true)" · settings matched" else " · settings unverified/mismatch"
        state("Saving photograph…",false)
        val record=org.json.JSONObject().put("version","0.5.0").put("utc",java.time.Instant.now().toString())
            .put("camera_id",p.cameraId).put("mode",p.settings.mode).put("ev",p.settings.ev)
            .put("requested_iso",p.choice?.iso?:org.json.JSONObject.NULL).put("requested_exposure_ns",p.choice?.timeNs?:org.json.JSONObject.NULL)
            .put("actual_iso",iso?:org.json.JSONObject.NULL).put("actual_exposure_ns",time?:org.json.JSONObject.NULL)
            .put("actual_frame_ns",r.get(R.SENSOR_FRAME_DURATION)?:org.json.JSONObject.NULL)
            .put("actual_ois",r.get(R.LENS_OPTICAL_STABILIZATION_MODE)?:org.json.JSONObject.NULL)
            .put("actual_af_state",r.get(R.CONTROL_AF_STATE)?:org.json.JSONObject.NULL)
            .put("actual_awb_state",r.get(R.CONTROL_AWB_STATE)?:org.json.JSONObject.NULL)
            .put("preview_confirmed_frames",previewEvidence)
            .put("actual_noise_reduction",r.get(R.NOISE_REDUCTION_MODE)?:org.json.JSONObject.NULL)
            .put("matched",matched?:org.json.JSONObject.NULL).put("decision",p.choice?.reason?:"Native AE")
            .put("capture_ms",SystemClock.elapsedRealtime()-p.start).put("look_requested",p.settings.look).put("strength",p.settings.strength)
            .put("scene_mean",p.meter?.mean?:org.json.JSONObject.NULL).put("motion_proxy",p.meter?.motion?:org.json.JSONObject.NULL)
        storage.execute{
            val result=runCatching{
                val stem="PRO_"+System.currentTimeMillis()+"_"+UUID.randomUUID().toString().take(6)
                val original=save(bytes,stem+"_ORIGINAL.jpg")
                record.put("original_saved",true).put("original_filename",stem+"_ORIGINAL.jpg")
                val started=SystemClock.elapsedRealtime()
                val graded=try{CinemaProcessor.process(ctx,bytes,p.settings.look,p.settings.strength)}
                    catch(t:OutOfMemoryError){record.put("grade_error","Memory budget exceeded");null}
                    catch(t:Exception){record.put("grade_error",t.javaClass.simpleName);null}
                if(graded!=null){
                    record.put("look_applied",graded.profile).put("lut_version",CinemaColor.VERSION)
                        .put("image_mean",graded.stats.mean).put("image_shadows",graded.stats.shadows).put("image_highlights",graded.stats.highlights)
                    val out=runCatching{save(graded.bytes,stem+"_"+graded.profile.uppercase(java.util.Locale.US)+".jpg")}
                    out.getOrNull()?.let{record.put("graded_saved",true)}
                    if(out.isFailure)record.put("grade_error",out.exceptionOrNull()?.javaClass?.simpleName)
                    record.put("processing_ms",SystemClock.elapsedRealtime()-started)
                    out.getOrNull()?.let{it.first to ("Saved "+graded.profile+" + original")} ?: (original.first to "Original saved · grade export failed")
                }else{
                    record.put("look_applied","Off")
                    original.first to if(record.has("grade_error"))"Original saved · grading failed" else "Original saved"
                }
            }
            record.put("save_status",if(result.isSuccess)"SAVED" else "FAILED")
            runCatching{CaptureLog.append(ctx,record)}
            h.post{
                saving=false
                main.post{listener.saved(result.fold({it.second+" · "+detail},{ "Save failed: "+it.javaClass.simpleName }),result.getOrNull()?.first)}
                if(ready)state(if(manualRejected)"Ready · adaptive fallback to AE" else "Ready",true)
            }
        }
    }
    private fun save(bytes:ByteArray,name:String):Pair<Uri?,String>{
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,o)
        require(o.outWidth>0&&o.outHeight>0){"Invalid JPEG"}
        if(Build.VERSION.SDK_INT>=29){
            val resolver=ctx.contentResolver
            val values=ContentValues().apply{put(MediaStore.Images.Media.DISPLAY_NAME,name);put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");put(MediaStore.Images.Media.RELATIVE_PATH,"DCIM/ProCamera");put(MediaStore.Images.Media.IS_PENDING,1)}
            val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)?:error("MediaStore insert failed")
            try{
                resolver.openOutputStream(uri,"w")?.use{it.write(bytes)}?:error("Cannot write image")
                val done=ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)}
                require(resolver.update(uri,done,null,null)==1){"Publish failed"}
                return uri to "Saved to gallery"
            }catch(e:Exception){runCatching{resolver.delete(uri,null,null)};throw e}
        }
        val dir=File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)?:ctx.filesDir,"ProCamera")
        require(dir.exists()||dir.mkdirs())
        File(dir,name).writeBytes(bytes)
        return null to "Saved in app pictures (Android 9)"
    }
}
