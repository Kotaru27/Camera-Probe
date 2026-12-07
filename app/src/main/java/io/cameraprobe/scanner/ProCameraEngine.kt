package io.cameraprobe.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.params.MeteringRectangle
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
        fun saved(message:String,uri:Uri?,record:org.json.JSONObject)
    }
    data class Info(val id:String,val front:Boolean,val sensor:Int,val preview:Size,val output:Size,
                    val limits:ProExposure.Limits?,val focusMax:Float,val wbModes:IntArray,val ois:Boolean,val analysis:Boolean)
    data class Settings(val mode:String="Adaptive",val iso:Int=100,val timeNs:Long=8_333_333L,val ev:Double=0.0,
                        val focus:Float?=null,val wb:Int=Q.CONTROL_AWB_MODE_AUTO,val ois:Boolean=true,val look:String="Auto",val strength:Int=65)
    data class Metering(val iso:Int?,val exposure:Long?,val focus:Float?,val scene:SceneMeter.Reading?,val planned:ProExposure.Decision?,val aeState:Int?,val phase:String,val focusState:Int?,val wbState:Int?,val oisState:Int?,val look:String,val strength:Int,val lookPixels:IntArray?,val readiness:String,val subject:String,val guidance:String,val faceMode:Boolean,val faceCount:Int,val cameraId:String,val tapConfirmed:Boolean,val lookDim:Boolean)
    private data class Target(val id:String,val texture:SurfaceTexture,val analysis:Boolean=true)
    private data class Shot(val start:Long,val settings:Settings,val cameraId:String,val meter:ProExposure.Scene?,val previewIso:Int?,val previewTime:Long?,val previewEv:Int?,val requestedEv:Int,val dim:Boolean?,val aeLock:Boolean,val subject:String,val readiness:String,val degrees:Int,var plan:AutoProCapture.Plan,var result:TotalCaptureResult?=null,var jpeg:ByteArray?=null,var timestamp:Long?=null)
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
    private val sensorDisabled=mutableSetOf<String>()
    private var policy=AutoPreviewPolicy()
    private var compensation=0
    private var compensationDisabled=false
    private var compensationSince=0L
    private var compensationMismatch=0
    private var lastPolicyFrame=0L
    private var lookName="Natural"
    private var lookStrength=45
    private var lookLut:CinemaColor.Lut?=null
    private var lookDim=false
    private var lastLookFrame=0L
    private var lookPixels:IntArray?=null
    private var previewEpoch=0L
    private val readiness=CaptureReadiness()
    private var readinessLabel="Analysing"
    private var faceEnabled=false
    private var subjectDisabled=false
    private var faceCount=0
    private var faceCandidate:SubjectPolicy.Box?=null
    private var faceRegion:SubjectPolicy.Box?=null
    private var faceVotes=0
    private var faceSeenAt=0L
    private var subjectChangedAt=0L
    private var tapRegion:SubjectPolicy.Box?=null
    private var tapUntil=0L
    private var tapTriggered=false
    private var lastSubjectAt=0L
    private var subjectLabel="General scene"
    private var guidance="Keep your subject inside the frame"
    private var facePriority=false
    private var generalLook=AutoPreviewPolicy.Look("Natural",45,false)
    private fun rectBox(r:Rect)=SubjectPolicy.Box(r.left.toDouble(),r.top.toDouble(),r.right.toDouble(),r.bottom.toDouble())
    private fun sensorCrop(r:TotalCaptureResult):SubjectPolicy.Box?{
        val i=info?:return null;val c=chars?:return null
        val active=if(r.get(R.DISTORTION_CORRECTION_MODE)==R.DISTORTION_CORRECTION_MODE_OFF)c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)?:c.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE) else c.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val box=rectBox(r.get(R.SCALER_CROP_REGION)?:active?:return null)
        return if(box.valid())SubjectPolicy.crop(box,i.preview.width.toDouble()/i.preview.height) else null
    }
    private fun supportsRegion(key:Q.Key<Array<MeteringRectangle>>,max:Int)=max>0&&chars?.availableCaptureRequestKeys.orEmpty().contains(key)
    private fun applySubject(b:Q.Builder){
        val c=chars?:return
        if(subjectDisabled)return
        if(faceEnabled)b.set(Q.STATISTICS_FACE_DETECT_MODE,Q.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        val region=tapRegion?:faceRegion?:return
        val rect=Rect(region.l.toInt(),region.t.toInt(),region.r.toInt(),region.b.toInt())
        if(rect.width()<=0||rect.height()<=0)return
        val regions=arrayOf(MeteringRectangle(rect,if(tapRegion!=null)850 else 650))
        if(supportsRegion(Q.CONTROL_AE_REGIONS,c.get(C.CONTROL_MAX_REGIONS_AE)?:0))b.set(Q.CONTROL_AE_REGIONS,regions)
        if(supportsRegion(Q.CONTROL_AF_REGIONS,c.get(C.CONTROL_MAX_REGIONS_AF)?:0))b.set(Q.CONTROL_AF_REGIONS,regions)
    }
    private fun setLook(look:AutoPreviewPolicy.Look){
        if(lookLut==null||look.profile!=lookName||look.strength!=lookStrength||look.dim!=lookDim){
            lookName=look.profile;lookStrength=look.strength;lookDim=look.dim
            lookLut=CinemaColor.Lut(lookName,lookStrength,lookDim);lastLookFrame=0;readiness.reset()
        }
    }
    private fun changeSubject(now:Long,trigger:Int?=null){
        subjectChangedAt=now;readiness.reset();policy.compensationChanged(now)
        if(tapRegion!=null||facePriority){compensation=0;compensationSince=now;compensationMismatch=0}
        try{repeatPreview(trigger)}catch(e:Exception){
            subjectDisabled=true;faceEnabled=false;faceRegion=null;tapRegion=null;tapTriggered=false;facePriority=false;faceCount=0
            subjectLabel="Native subject fallback";setLook(generalLook)
            try{repeatPreview()}catch(f:Exception){ready=false;state("Subject request rejected · reconnect",false)}
        }
    }
    private fun updateSubject(r:TotalCaptureResult,now:Long){
        if(subjectDisabled||now-lastSubjectAt<200||shot!=null||saving)return
        lastSubjectAt=now
        val crop=sensorCrop(r)?:return
        if(tapRegion!=null&&now>=tapUntil){tapRegion=null;val cancel=if(tapTriggered)Q.CONTROL_AF_TRIGGER_CANCEL else null;tapTriggered=false;changeSubject(now,cancel);return}
        val faces=if(faceEnabled&&r.get(R.STATISTICS_FACE_DETECT_MODE)==R.STATISTICS_FACE_DETECT_MODE_SIMPLE)
            r.get(R.STATISTICS_FACES)?.filter{it.score>=60}.orEmpty() else emptyList()
        faceCount=faces.size
        val next=SubjectPolicy.union(faces.map{rectBox(it.bounds)},crop)
        if(next!=null){
            faceSeenAt=now
            if(!SubjectPolicy.different(faceCandidate,next,crop))faceVotes=(faceVotes+1).coerceAtMost(4) else {faceCandidate=next;faceVotes=1}
            if(faceVotes>=4&&now-subjectChangedAt>=1800&&SubjectPolicy.different(faceRegion,next,crop)){
                faceRegion=next;facePriority=true;setLook(CaptureQuality.faceLook())
                if(tapRegion==null){subjectLabel="Face-region priority";changeSubject(now);return}
            }
        }else if(faceRegion!=null&&now-faceSeenAt>=2400){
            faceRegion=null;faceCandidate=null;faceVotes=0;facePriority=false;setLook(generalLook)
            if(tapRegion==null){subjectLabel="General scene";changeSubject(now);return}
        }else if(next==null){faceCandidate=null;faceVotes=0}
        subjectLabel=when{tapRegion!=null->"Tap subject";faceRegion!=null->"Face-region priority";else->"General scene"}
        guidance=SubjectPolicy.framing(faceRegion,crop)
    }
    fun focusAt(x:Double,y:Double,cameraId:String){h.post{
        val i=info?:return@post;val c=chars?:return@post
        val r=last?:return@post;val now=SystemClock.elapsedRealtime()
        if(!ready||shot!=null||saving||subjectDisabled||i.id!=cameraId||now-lastAt>500||!x.isFinite()||!y.isFinite())return@post
        if(!supportsRegion(Q.CONTROL_AF_REGIONS,c.get(C.CONTROL_MAX_REGIONS_AF)?:0)&&!supportsRegion(Q.CONTROL_AE_REGIONS,c.get(C.CONTROL_MAX_REGIONS_AE)?:0)){
            state("Tap priority unavailable on this lens",true);return@post
        }
        val crop=sensorCrop(r)?:return@post
        tapRegion=SubjectPolicy.tapRegion(SubjectPolicy.toSensor(x,y,i.sensor,i.front,crop),crop)
        tapUntil=now+3500;subjectLabel="Tap subject"
        val canTrigger=supportsRegion(Q.CONTROL_AF_REGIONS,c.get(C.CONTROL_MAX_REGIONS_AF)?:0)&&(i.focusMax>0f)&&c.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AF_TRIGGER)
        tapTriggered=canTrigger
        changeSubject(now,if(canTrigger)Q.CONTROL_AF_TRIGGER_START else null)
    }}
    private val stoppedCallbacks=mutableListOf<()->Unit>()
    fun ids():List<String> = runCatching{manager.cameraIdList.toList()}.getOrDefault(emptyList())
    fun label(id:String):String = runCatching{when(manager.getCameraCharacteristics(id).get(C.LENS_FACING)){C.LENS_FACING_BACK->"Rear";C.LENS_FACING_FRONT->"Front";else->"Camera"}}.getOrDefault("Camera")+" · "+id
    private fun state(s:String,r:Boolean)=main.post{listener.state(s,r)}
    fun open(id:String,texture:SurfaceTexture){h.post{
        if(destroyed)return@post
        desired=Target(id,texture)
        if(current?.id==id&&current?.texture===texture&&(opening||ready)&&!closing){
            desired=current
            if(ready){info?.let{i->main.post{listener.configured(i)}};state("Ready",shot==null&&!saving)}
            return@post
        }
        closeCurrent()
        pump()
    }}
    fun stop(after:()->Unit={}){h.post{desired=null;stoppedCallbacks.add(after);closeCurrent();pump()}}
    fun destroy(){h.post{destroyed=true;desired=null;closeCurrent();pump();storage.shutdown()}}
    private fun closeReaders(){
        ready=false;shot=null;last=null;scene=null;readiness.reset();readinessLabel="Analysing";faceEnabled=false;subjectDisabled=false;faceCount=0;faceCandidate=null;faceRegion=null;faceVotes=0;faceSeenAt=0;subjectChangedAt=0;tapRegion=null;tapUntil=0;tapTriggered=false;lastSubjectAt=0;facePriority=false;generalLook=AutoPreviewPolicy.Look("Natural",45,false);subjectLabel="General scene";guidance="Keep your subject inside the frame";lastAt=0L;sceneAt=0L;policy=AutoPreviewPolicy();compensation=0;compensationDisabled=false;compensationSince=0L;compensationMismatch=0;lastPolicyFrame=0L;lookPixels=null;lookLut=null;lookName="Natural";lookStrength=45;lookDim=false;lastLookFrame=0;previewEpoch++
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
        current=t;opening=true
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
            faceEnabled=c.get(C.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(Q.STATISTICS_FACE_DETECT_MODE_SIMPLE)==true&&(c.get(C.STATISTICS_INFO_MAX_FACE_COUNT)?:0)>0&&c.availableCaptureRequestKeys.orEmpty().contains(Q.STATISTICS_FACE_DETECT_MODE)&&c.availableCaptureResultKeys.orEmpty().contains(R.STATISTICS_FACES)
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
            settings=settings.copy(mode="Automatic",iso=limits?.let{settings.iso.coerceIn(it.isoMin,it.isoMax)}?:settings.iso,
                timeNs=limits?.let{settings.timeNs.coerceIn(it.timeMin,it.timeMax)}?:settings.timeNs,focus=null,wb=Q.CONTROL_AWB_MODE_AUTO)
            d.createCaptureSession(listOfNotNull(surface,jpegReader?.surface,yuvReader?.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){
                    if(desired!=t||device!==d||closing){s.close();return}
                    session=s
                    try{try{repeatPreview()}catch(e:Exception){if(!faceEnabled)throw e;faceEnabled=false;subjectDisabled=true;repeatPreview()};ready=true;main.post{listener.configured(i)};state(if(t.analysis)"Ready · live analysis" else "Ready · automatic fallback",!saving)}
                    catch(e:Exception){reject(t,e.message?:"Preview request")}
                }
                override fun onConfigureFailed(s:CameraCaptureSession){s.close();if(desired==t&&device===d&&!closing)reject(t,"Stream combination rejected")}
            },h)
        }catch(e:Exception){reject(t,e.message?:e.javaClass.simpleName)}
    }
    private fun controls(b:Q.Builder){
        val i=info?:return;val c=chars?:return
        val af=(c.get(C.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf())
        val focus=settings.focus
        if(focus!=null&&i.focusMax>0f){b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_OFF);b.set(Q.LENS_FOCUS_DISTANCE,focus.coerceIn(0f,i.focusMax))}
        else if(af.contains(Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE))b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        else if(af.contains(Q.CONTROL_AF_MODE_AUTO))b.set(Q.CONTROL_AF_MODE,Q.CONTROL_AF_MODE_AUTO)
        if(i.wbModes.contains(settings.wb)&&settings.wb!=Q.CONTROL_AWB_MODE_OFF)b.set(Q.CONTROL_AWB_MODE,settings.wb)
        if(i.ois&&settings.ois)b.set(Q.LENS_OPTICAL_STABILIZATION_MODE,Q.LENS_OPTICAL_STABILIZATION_MODE_ON)
        else if(c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(Q.LENS_OPTICAL_STABILIZATION_MODE_OFF)==true)b.set(Q.LENS_OPTICAL_STABILIZATION_MODE,Q.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        applySubject(b)
        val range=c.get(C.CONTROL_AE_COMPENSATION_RANGE);val step=c.get(C.CONTROL_AE_COMPENSATION_STEP)?.toDouble()
        if(range!=null&&step!=null&&step>0&&c.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AE_EXPOSURE_COMPENSATION)){
            b.set(Q.CONTROL_AE_EXPOSURE_COMPENSATION,compensation.coerceIn(range.lower,range.upper))
        }
    }
    private fun updateLook(read:SceneMeter.Reading,now:Long){
        val stats=read.stats?:return
        val r=last
        if(ready&&shot==null&&!saving&&r!=null&&now-lastAt<500&&read.timestamp!=lastPolicyFrame){
            lastPolicyFrame=read.timestamp
            val ev=AutoPreviewPolicy.exposureEv(r.get(R.SENSOR_SENSITIVITY),r.get(R.SENSOR_EXPOSURE_TIME))
            val timestamp=r.get(R.SENSOR_TIMESTAMP)
            val aligned=timestamp!=null&&abs(timestamp-read.timestamp)<250_000_000L
            val range=chars?.get(C.CONTROL_AE_COMPENSATION_RANGE)
            val step=if(chars?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AE_EXPOSURE_COMPENSATION))chars?.get(C.CONTROL_AE_COMPENSATION_STEP)?.toDouble()?:0.0 else 0.0
            if(ev!=null&&aligned){
                val change=policy.observe(AutoPreviewPolicy.Observation(now,stats,read.signature,ev,isConverged(r)),if(compensationDisabled)0.0 else step,range?.lower?:0,range?.upper?:0)
                if(change!=null){
                    generalLook=change.look
                    if(!facePriority)setLook(generalLook)
                    if(!facePriority&&tapRegion==null&&!compensationDisabled&&change.compensation!=compensation){
                        compensation=change.compensation;compensationSince=now;compensationMismatch=0
                        policy.compensationChanged(now)
                        try{repeatPreview()}catch(e:Exception){
                            compensationDisabled=true;compensation=0
                            try{repeatPreview()}catch(f:Exception){ready=false;state("Preview rejected · reconnect camera",false)}
                        }
                    }
                }
            }
        }
        if(now-lastLookFrame>=350){
            val source=read.sample?:return
            val lut=lookLut?:return
            lookPixels=IntArray(source.size){lut.apply(source[it])};lastLookFrame=now
        }
    }
    private fun repeatPreview(trigger:Int?=null){
        val epoch=++previewEpoch
        val b=device!!.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        b.addTarget(surface!!);yuvReader?.let{b.addTarget(it.surface)}
        controls(b)
        b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_ON)
        if(chars?.get(C.CONTROL_AE_LOCK_AVAILABLE)==true&&chars?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AE_LOCK))b.set(Q.CONTROL_AE_LOCK,false)
        session!!.setRepeatingRequest(b.build(),object:CameraCaptureSession.CaptureCallback(){
            override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){
                if(session!==s||epoch!=previewEpoch)return
                val now=SystemClock.elapsedRealtime();last=r;lastAt=now
                if(!compensationDisabled&&compensation!=0&&now-compensationSince>2200L&&shot==null&&!saving){
                    if(r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION)==compensation)compensationMismatch=0 else compensationMismatch++
                    if(compensationMismatch>=6){
                        compensationDisabled=true;compensation=0;policy.compensationChanged(now)
                        try{repeatPreview()}catch(e:Exception){ready=false;state("Preview rejected · reconnect camera",false)}
                        return
                    }
                }
                updateSubject(r,now)
                if(epoch!=previewEpoch)return
                if(now-notifyAt>=220){
                    notifyAt=now
                    val phase=when{
                        compensationDisabled->"Auto · native fallback"
                        !isConverged(r)->"Auto · metering"
                        else->"Auto · stable AE"
                    }
                    val nearLimit=chars?.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                    val fixed=nearLimit!=null&&nearLimit<=0f
                    val motion=scene?.takeIf{now-sceneAt<900&&it.scene.valid}?.scene?.motion
                    val lensMoving=r.get(R.LENS_STATE)?.let{it==R.LENS_STATE_MOVING}
                    val quality=CaptureQuality.hint(fixed,r.get(R.CONTROL_AF_STATE),lensMoving,r.get(R.LENS_FOCUS_DISTANCE),nearLimit,r.get(R.SENSOR_EXPOSURE_TIME),motion)
                    readinessLabel=readiness.evaluate(now,r.get(R.CONTROL_AE_STATE),r.get(R.CONTROL_AF_STATE),r.get(R.CONTROL_AWB_STATE),fixed,lookLut!=null&&now-lastLookFrame<900,info?.analysis==true,now-subjectChangedAt<900,quality)
                    val m=Metering(r.get(R.SENSOR_SENSITIVITY),r.get(R.SENSOR_EXPOSURE_TIME),r.get(R.LENS_FOCUS_DISTANCE),scene?.takeIf{now-sceneAt<900},sensorPlan(now,r).decision,r.get(R.CONTROL_AE_STATE),phase,r.get(R.CONTROL_AF_STATE),r.get(R.CONTROL_AWB_STATE),r.get(R.LENS_OPTICAL_STABILIZATION_MODE),if(lookLut==null)"Auto" else lookName,if(lookLut==null)0 else lookStrength,lookPixels?.takeIf{now-lastLookFrame<900},readinessLabel,subjectLabel,guidance,r.get(R.STATISTICS_FACE_DETECT_MODE)==R.STATISTICS_FACE_DETECT_MODE_SIMPLE&&!subjectDisabled,faceCount,info?.id.orEmpty(),tapRegion?.let{target->
                        (r.get(R.CONTROL_AF_STATE)==R.CONTROL_AF_STATE_FOCUSED_LOCKED||r.get(R.CONTROL_AF_STATE)==R.CONTROL_AF_STATE_PASSIVE_FOCUSED)&&r.get(R.CONTROL_AF_REGIONS)?.any{region->region.meteringWeight>0&&SubjectPolicy.overlap(target,rectBox(region.rect))>=0.5}==true
                    }==true,lookDim)
                    main.post{listener.metering(m)}
                }
            }
        },h)
        if(trigger!=null&&chars?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AF_TRIGGER)){
            b.set(Q.CONTROL_AF_TRIGGER,trigger)
            session!!.capture(b.build(),null,h)
        }
    }
    private fun sensorPlan(now:Long,r:TotalCaptureResult?):AutoProCapture.Plan{
        val i=info?:return AutoProCapture.Plan(null,"Native fallback · camera unavailable")
        val c=chars?:return AutoProCapture.Plan(null,"Native fallback · characteristics unavailable")
        val keys=c.availableCaptureRequestKeys.orEmpty()
        val resultKeys=c.availableCaptureResultKeys.orEmpty()
        val supported=i.limits!=null&&listOf(Q.CONTROL_AE_MODE,Q.SENSOR_SENSITIVITY,Q.SENSOR_EXPOSURE_TIME,Q.SENSOR_FRAME_DURATION).all{keys.contains(it)}&&
            c.get(C.CONTROL_AE_AVAILABLE_MODES)?.contains(Q.CONTROL_AE_MODE_OFF)==true&&
            listOf(R.CONTROL_AE_MODE,R.SENSOR_SENSITIVITY,R.SENSOR_EXPOSURE_TIME,R.SENSOR_FRAME_DURATION).all{resultKeys.contains(it)}
        val read=scene?.takeIf{now-sceneAt<600}
        val timestamp=r?.get(R.SENSOR_TIMESTAMP)
        val aligned=timestamp!=null&&read!=null&&abs(timestamp-read.timestamp)<250_000_000L
        val boost=r?.get(R.CONTROL_POST_RAW_SENSITIVITY_BOOST)
        if((boost!=null&&!keys.contains(Q.CONTROL_POST_RAW_SENSITIVITY_BOOST)&&boost!=100)||
            keys.contains(Q.CONTROL_POST_RAW_SENSITIVITY_BOOST)&&boost==null)
            return AutoProCapture.Plan(null,"Native fallback · sensitivity boost unverified")
        val ae=r?.get(R.CONTROL_AE_STATE)
        val stable=r!=null&&now-lastAt<400&&(ae==R.CONTROL_AE_STATE_CONVERGED||ae==R.CONTROL_AE_STATE_LOCKED)&&
            r.get(R.CONTROL_AE_MODE)==R.CONTROL_AE_MODE_ON&&r.get(R.LENS_STATE)!=R.LENS_STATE_MOVING&&
            now-subjectChangedAt>=900&&(compensation==0||r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION)==compensation)
        return AutoProCapture.choose(i.limits,supported,i.id in sensorDisabled,AutoProCapture.Evidence(
            r?.get(R.SENSOR_SENSITIVITY),r?.get(R.SENSOR_EXPOSURE_TIME),read?.scene,stable,aligned,compensation,boost))
    }
    private fun isConverged(r:TotalCaptureResult):Boolean{
        val ae=r.get(R.CONTROL_AE_STATE)
        return ae==R.CONTROL_AE_STATE_CONVERGED||ae==R.CONTROL_AE_STATE_LOCKED||ae==R.CONTROL_AE_STATE_FLASH_REQUIRED
    }
    fun capture(deviceDegrees:Int){h.post{
        if(!ready||shot!=null||saving){state("Camera busy or unavailable",false);return@post}
        val i=info?:return@post
        val now=SystemClock.elapsedRealtime()
        val fresh=last?.takeIf{now-lastAt<500}
        val lookFresh=lookLut!=null&&now-lastLookFrame<900
        val frozen=if(lookFresh)settings.copy(look=lookName,strength=lookStrength) else settings.copy(look="Auto",strength=45)
        val lock=fresh!=null&&isConverged(fresh)&&(fresh.get(R.CONTROL_AE_EXPOSURE_COMPENSATION)?:0)==compensation&&chars?.get(C.CONTROL_AE_LOCK_AVAILABLE)==true&&chars?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AE_LOCK)
        val p=Shot(now,frozen,i.id,scene?.takeIf{now-sceneAt<800}?.scene,fresh?.get(R.SENSOR_SENSITIVITY),fresh?.get(R.SENSOR_EXPOSURE_TIME),fresh?.get(R.CONTROL_AE_EXPOSURE_COMPENSATION),compensation,if(lookFresh)lookDim else null,lock,subjectLabel,if(fresh==null||now-notifyAt>500)"Unverified · stale metering" else readinessLabel,deviceDegrees,sensorPlan(now,fresh));shot=p
        state("Capturing…",false)
        submitStill(p)
    }}
    private fun submitStill(p:Shot){
        val i=info?:return captureFailed(p,"Camera unavailable")
        try{
            val b=device!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(jpegReader!!.surface);controls(b)
            b.set(Q.JPEG_QUALITY,95.toByte())
            val c=chars
            if(c!=null&&c.availableCaptureRequestKeys.orEmpty().contains(Q.NOISE_REDUCTION_MODE)&&c.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.contains(Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)==true){
                b.set(Q.NOISE_REDUCTION_MODE,Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            }
            b.set(Q.JPEG_ORIENTATION,(i.sensor+(if(i.front)-p.degrees else p.degrees)+360)%360)
            val d=p.plan.decision
            if(d!=null){
                // Only this still request changes sensor control; repeating preview is untouched.
                b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_OFF)
                b.set(Q.SENSOR_SENSITIVITY,d.iso)
                b.set(Q.SENSOR_EXPOSURE_TIME,d.timeNs)
                b.set(Q.SENSOR_FRAME_DURATION,d.frameNs)
                if(c?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_AE_LOCK))b.set(Q.CONTROL_AE_LOCK,false)
                p.plan.boost?.let{if(c?.availableCaptureRequestKeys.orEmpty().contains(Q.CONTROL_POST_RAW_SENSITIVITY_BOOST))b.set(Q.CONTROL_POST_RAW_SENSITIVITY_BOOST,it)}
            }else{
                b.set(Q.CONTROL_AE_MODE,Q.CONTROL_AE_MODE_ON)
                if(p.aeLock)b.set(Q.CONTROL_AE_LOCK,true)
            }
            val request=b.build()
            session!!.capture(request,object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(s:CameraCaptureSession,q:Q,r:TotalCaptureResult){if(shot===p&&session===s){p.result=r;complete(p)}}
                override fun onCaptureFailed(s:CameraCaptureSession,q:Q,f:CaptureFailure){if(shot===p&&session===s)captureFailed(p,"Capture rejected")}
            },h)
            h.postDelayed({if(shot===p)captureFailed(p,"Capture timed out")},8000)
        }catch(e:Exception){
            if(p.plan.decision!=null){
                sensorDisabled.add(p.cameraId)
                p.plan=AutoProCapture.Plan(null,"Native fallback · sensor request rejected")
                submitStill(p)
            }else captureFailed(p,"Request failed: "+e.javaClass.simpleName)
        }
    }
    private fun captureFailed(p:Shot,reason:String){
        if(shot!==p)return
        if(p.plan.decision!=null)sensorDisabled.add(p.cameraId)
        shot=null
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
        val previewExposure=AutoPreviewPolicy.exposureEv(p.previewIso,p.previewTime)
        val captureExposure=AutoPreviewPolicy.exposureEv(iso,time)
        val matched=AutoProCapture.matched(p.plan,r.get(R.CONTROL_AE_MODE)?.let{it==R.CONTROL_AE_MODE_OFF},iso,time,r.get(R.SENSOR_FRAME_DURATION),r.get(R.CONTROL_POST_RAW_SENSITIVITY_BOOST))
        if(p.plan.decision!=null&&matched!=true)sensorDisabled.add(p.cameraId)
        val mode=when{matched==true->"Auto Pro · sensor verified";p.plan.decision!=null->"Auto Pro · sensor unverified";else->"Native AE"}
        val detail="ISO "+(iso?:"?")+" · "+(time?.let{String.format(java.util.Locale.US,"%.2f ms",it/1e6)}?:"?")+
            " · "+mode
        state("Saving photograph…",false)
        val record=org.json.JSONObject().put("version","0.13.0").put("utc",java.time.Instant.now().toString())
            .put("camera_id",p.cameraId).put("mode",mode).put("actual_ae_mode",r.get(R.CONTROL_AE_MODE)?:org.json.JSONObject.NULL).put("capture_readiness",p.readiness).put("subject_mode",p.subject)
            .put("af_region_reported",r.get(R.CONTROL_AF_REGIONS)?.any{it.meteringWeight>0}?:org.json.JSONObject.NULL)
            .put("ae_region_reported",r.get(R.CONTROL_AE_REGIONS)?.any{it.meteringWeight>0}?:org.json.JSONObject.NULL)
            .put("requested_ae_compensation_index",p.requestedEv)
            .put("preview_ae_compensation_index",p.previewEv?:org.json.JSONObject.NULL)
            .put("actual_ae_compensation_index",r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION)?:org.json.JSONObject.NULL)
            .put("look_dim_override",p.dim?:org.json.JSONObject.NULL)
            .put("preview_iso",p.previewIso?:org.json.JSONObject.NULL).put("preview_exposure_ns",p.previewTime?:org.json.JSONObject.NULL)
            .put("preview_capture_exposure_delta_ev",if(previewExposure!=null&&captureExposure!=null)captureExposure-previewExposure else org.json.JSONObject.NULL)
            .put("ae_lock_requested",p.aeLock&&p.plan.decision==null).put("actual_ae_lock",r.get(R.CONTROL_AE_LOCK)?:org.json.JSONObject.NULL)
            .put("requested_iso",p.plan.decision?.iso?:org.json.JSONObject.NULL).put("requested_exposure_ns",p.plan.decision?.timeNs?:org.json.JSONObject.NULL)
            .put("requested_frame_ns",p.plan.decision?.frameNs?:org.json.JSONObject.NULL)
            .put("requested_boost",p.plan.boost?:org.json.JSONObject.NULL).put("actual_boost",r.get(R.CONTROL_POST_RAW_SENSITIVITY_BOOST)?:org.json.JSONObject.NULL)
            .put("actual_iso",iso?:org.json.JSONObject.NULL).put("actual_exposure_ns",time?:org.json.JSONObject.NULL)
            .put("actual_frame_ns",r.get(R.SENSOR_FRAME_DURATION)?:org.json.JSONObject.NULL)
            .put("actual_ois",r.get(R.LENS_OPTICAL_STABILIZATION_MODE)?:org.json.JSONObject.NULL)
            .put("actual_af_state",r.get(R.CONTROL_AF_STATE)?:org.json.JSONObject.NULL)
            .put("actual_focus_distance",r.get(R.LENS_FOCUS_DISTANCE)?:org.json.JSONObject.NULL)
            .put("actual_lens_state",r.get(R.LENS_STATE)?:org.json.JSONObject.NULL)
            .put("motion_proxy_valid",p.meter?.valid?:org.json.JSONObject.NULL)
            .put("actual_awb_state",r.get(R.CONTROL_AWB_STATE)?:org.json.JSONObject.NULL)
            .put("actual_noise_reduction",r.get(R.NOISE_REDUCTION_MODE)?:org.json.JSONObject.NULL)
            .put("matched",matched?:org.json.JSONObject.NULL).put("decision",p.plan.reason)
            .put("requested_sensor_change",p.plan.changed?:org.json.JSONObject.NULL)
            .put("actual_sensor_change",if(iso!=null&&time!=null&&p.previewIso!=null&&p.previewTime!=null)iso!=p.previewIso||time!=p.previewTime else org.json.JSONObject.NULL)
            .put("requested_correction_ev",if(p.plan.decision!=null)p.plan.correctionEv else org.json.JSONObject.NULL)
            .put("capture_ms",SystemClock.elapsedRealtime()-p.start).put("look_requested",p.settings.look).put("strength",p.settings.strength)
            .put("scene_mean",p.meter?.mean?:org.json.JSONObject.NULL).put("motion_proxy",p.meter?.motion?:org.json.JSONObject.NULL)
        p.meter?.regions?.let{v->
            record.put("region_p05",v.p05).put("region_p50",v.p50).put("region_p95",v.p95).put("region_p99",v.p99)
                .put("region_center_mean",v.center).put("region_surround_mean",v.surround)
                .put("region_near_white_fraction",v.nearWhite).put("region_clipped_fraction",v.clipped)
                .put("region_center_edge_proxy",v.centerEdges).put("region_surround_edge_proxy",v.surroundEdges)
        }
        record.put("regional_advice",p.meter?.regionalAdvice?.reason?:org.json.JSONObject.NULL)
            .put("regional_advice_ev",p.meter?.regionalAdvice?.ev?:org.json.JSONObject.NULL)
        storage.execute{
            val result=runCatching{
                val stem="PRO_"+System.currentTimeMillis()+"_"+UUID.randomUUID().toString().take(6)
                val original=save(bytes,stem+"_ORIGINAL.jpg")
                record.put("original_saved",true).put("original_filename",stem+"_ORIGINAL.jpg")
                original.first?.let{record.put("original_uri",it.toString())}
                val started=SystemClock.elapsedRealtime()
                val graded=try{CinemaProcessor.process(ctx,bytes,p.settings.look,p.settings.strength,p.dim,iso)}
                    catch(t:OutOfMemoryError){record.put("grade_error","Memory budget exceeded");null}
                    catch(t:Exception){record.put("grade_error",t.javaClass.simpleName);null}
                if(graded!=null){
                    record.put("look_applied",graded.profile).put("lut_version",CinemaColor.VERSION)
                        .put("render_version",PhotoRender.VERSION).put("spatial_rendering",graded.plan.spatial).put("local_lighting",graded.localLighting)
                        .put("shadow_lift",graded.plan.shadowLift).put("highlight_shoulder",graded.plan.shoulder)
                        .put("local_contrast",graded.plan.localContrast).put("detail_strength",graded.plan.detail).put("noise_strength",graded.plan.noise)
                        .put("image_mean",graded.stats.mean).put("image_shadows",graded.stats.shadows).put("image_highlights",graded.stats.highlights)
                    graded.composition?.let{record.put("suggested_crop_ratio",it.ratio).put("suggested_crop_retained",it.retained)}
                    val out=runCatching{save(graded.bytes,stem+"_"+graded.profile.uppercase(java.util.Locale.US)+".jpg")}
                    out.getOrNull()?.let{record.put("graded_saved",true).put("graded_filename",stem+"_"+graded.profile.uppercase(java.util.Locale.US)+".jpg");it.first?.let{uri->record.put("graded_uri",uri.toString())}}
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
                main.post{listener.saved(result.fold({it.second+" · "+detail},{ "Save failed: "+it.javaClass.simpleName }),result.getOrNull()?.first,record)}
                if(ready)state("Ready",true)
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
