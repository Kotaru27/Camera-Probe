package io.cameraprobe.scanner

import android.Manifest
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.graphics.ImageDecoder
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.HapticFeedbackConstants
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.OrientationEventListener
import android.view.TextureView
import android.view.View
import android.view.MotionEvent
import org.json.JSONObject
import android.view.WindowInsets
import android.widget.*
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Portrait camera foundation; diagnostics remain a separate, unchanged activity. */
class ProActivity:Activity(),ProCameraEngine.Listener {
    private val baseColor=Color.rgb(10,11,12)
    private val panel=Color.rgb(25,26,27)
    private val mint=Color.rgb(219,230,219)
    private val white=Color.rgb(237,240,241)
    private val muted=Color.rgb(166,179,183)
    private lateinit var engine:ProCameraEngine
    private lateinit var preview:TextureView
    private lateinit var cameraLayer:FrameLayout
    private var gpu:GpuViewfinder?=null
    private val thermal=PreviewGrade.ThermalGate()
    private var nativeOnly=false
    private var thermalAt=0L
    private var thermalAllowed=true
    private var pendingGrade:PreviewGrade.Key?=null
    private var pendingVotes=0
    private var lastGradeAt=0L
    private lateinit var frame:FrameLayout
    private lateinit var histogram:Histogram
    private lateinit var status:TextView
    private lateinit var live:TextView
    private lateinit var planned:TextView
    private lateinit var saved:TextView
    private lateinit var lens:Button
    private lateinit var grid:Guide
    private var lensIndex=0
    private var detailsVisible=false
    private var shutterVisual=-1
    private lateinit var shutter:Button
    private lateinit var photo:Button
    private lateinit var diagnostics:Button
    private lateinit var lookCaption:TextView
    private lateinit var readinessText:TextView
    private lateinit var subjectText:TextView
    private lateinit var marker:FocusMarker
    private var lastRecord:JSONObject?=null
    private var ids=listOf<String>()
    private var info:ProCameraEngine.Info?=null
    private var lastUri:Uri?=null
    private var resumed=false
    private var launchingDiagnostics=false
    private var ready=false
    private var degrees=0
    private lateinit var sensors:SensorManager
    private var speed:Double?=null
    private var roll:Double?=null
    private var gyroAt=0L
    private var gravityAt=0L
    private val imu=object:SensorEventListener{
        override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int){}
        override fun onSensorChanged(event:SensorEvent){
            if(!resumed||event.values.size<3)return
            val x=event.values[0].toDouble();val y=event.values[1].toDouble();val z=event.values[2].toDouble()
            val now=android.os.SystemClock.elapsedRealtime()
            when(event.sensor.type){
                Sensor.TYPE_GYROSCOPE->{speed=MotionLevelPolicy.angularSpeed(x,y,z);gyroAt=now}
                Sensor.TYPE_GRAVITY->{roll=MotionLevelPolicy.roll(x,y,z);gravityAt=now}
            }
        }
    }
    private fun imuHint():String?{
        val now=android.os.SystemClock.elapsedRealtime()
        return MotionLevelPolicy.hint(speed?.takeIf{now-gyroAt<=500},roll?.takeIf{now-gravityAt<=500})
    }
    private var orientation:OrientationEventListener?=null
    private fun dp(x:Int)=(x*resources.displayMetrics.density+0.5f).toInt()
    private fun shape(color:Int,radius:Int=12,stroke:Int?=null)=GradientDrawable().apply{setColor(color);cornerRadius=dp(radius).toFloat();stroke?.let{setStroke(dp(1),it)}}
    private fun label(s:String,size:Float=13f,color:Int=white)=TextView(this).apply{text=s;textSize=size;setTextColor(color);includeFontPadding=false}
    private fun button(s:String,action:()->Unit)=Button(this).apply{
        text=s;isAllCaps=false;textSize=13f;setTextColor(white);minHeight=dp(48);minimumHeight=dp(48);minWidth=0;minimumWidth=0;setPadding(dp(9),dp(6),dp(9),dp(6))
        elevation=0f;stateListAnimator=null
        background=RippleDrawable(ColorStateList.valueOf(Color.argb(45,255,255,255)),shape(panel,24),null);setOnClickListener{action()}
    }
    private fun vertical()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun LinearLayout.weighted(v:View,w:Float=1f){addView(v,LinearLayout.LayoutParams(0,dp(46),w).apply{marginEnd=dp(4)})}
    private fun paintShutter(prepared:Boolean){
        val state=if(!ready)0 else if(prepared)2 else 1
        if(shutterVisual==state)return
        shutterVisual=state
        val ring=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(Color.TRANSPARENT);setStroke(dp(2),when(state){2->white;1->Color.rgb(205,178,130);else->Color.DKGRAY})}
        val fill=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(if(state==0)Color.rgb(80,81,82)else Color.rgb(244,242,236))}
        shutter.background=LayerDrawable(arrayOf(ring,fill)).apply{setLayerInset(1,dp(6),dp(6),dp(6),dp(6))}
    }
    private fun setDetails(show:Boolean){
        detailsVisible=show
        val visibility=if(show)View.VISIBLE else View.GONE
        for(v in listOf(live,planned,subjectText,status,histogram))v.visibility=visibility
    }
    private fun permitted()=checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        engine=ProCameraEngine(this,this)
        sensors=getSystemService(SENSOR_SERVICE) as SensorManager
        val root=vertical().apply{setBackgroundColor(baseColor);setPadding(dp(8),dp(4),dp(8),dp(8))}
        setContentView(root)
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,insets->
            val b=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left+dp(8),b.top+dp(4),b.right+dp(8),b.bottom+dp(8));insets
        }
        val header=row()
        header.addView(vertical().apply{
            addView(label("PRO CAMERA",16f).apply{setTypeface(typeface,Typeface.NORMAL);letterSpacing=0.12f})
            addView(label("AUTO PRO · 0.13",10f,muted).apply{letterSpacing=0.10f})
        },LinearLayout.LayoutParams(0,dp(48),1f))
        diagnostics=button("Settings"){showOptions()};header.addView(diagnostics,LinearLayout.LayoutParams(dp(88),dp(48)))
        root.addView(header)
        lens=button("Lens"){chooseLens()}.apply{contentDescription="Select available camera lens"}
        frame=FrameLayout(this).apply{setBackgroundColor(Color.BLACK);clipChildren=true}
        preview=TextureView(this).apply{contentDescription="Live camera viewfinder"}
        cameraLayer=FrameLayout(this).apply{clipChildren=true}
        cameraLayer.addView(preview,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        frame.addView(cameraLayer,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        if(Build.VERSION.SDK_INT>=33)gpu=GpuViewfinder(cameraLayer)
        grid=Guide(this).apply{visibility=View.INVISIBLE}
        frame.addView(grid,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        marker=FocusMarker(this)
        frame.addView(marker,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        preview.setOnTouchListener{v,event->
            if(event.action==MotionEvent.ACTION_UP){
                v.performClick()
                val i=info
                if(ready&&i!=null&&v.width>0&&v.height>0){
                    val x=(event.x/v.width).toDouble().coerceIn(0.0,1.0);val y=(event.y/v.height).toDouble().coerceIn(0.0,1.0)
                    marker.show(x.toFloat(),y.toFloat());engine.focusAt(x,y,i.id)
                }
            }
            true
        }
        preview.setOnClickListener{ /* Accessibility click is not a shutter. */ }
        histogram=Histogram(this).apply{contentDescription="Live luminance histogram";setBackground(shape(Color.argb(175,13,16,19),8))}
        frame.addView(histogram,FrameLayout.LayoutParams(dp(112),dp(60),Gravity.TOP or Gravity.END).apply{topMargin=dp(8);marginEnd=dp(8)})
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f))
        frame.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->layoutPreview()}
        live=label("Waiting for camera",12f,white).apply{setPadding(0,dp(7),0,dp(3))}
        planned=label("Adaptive exposure · waiting for meter",12f,mint)
        readinessText=label("Analysing scene",16f,mint).apply{setTypeface(typeface,Typeface.BOLD);setPadding(0,dp(8),0,dp(4));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        subjectText=label("General scene",12f,muted).apply{maxLines=2}
        readinessText.gravity=Gravity.CENTER
        root.addView(readinessText);root.addView(subjectText);root.addView(live);root.addView(planned)
        val lookRow=row().apply{setPadding(0,dp(4),0,dp(4))}
        lookCaption=label("Automatic look",11f,muted).apply{maxLines=2;gravity=Gravity.CENTER}
        lookRow.addView(lookCaption,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))
        root.addView(lookRow)
        status=label("Opening…",12f,mint).apply{setPadding(0,dp(4),0,dp(5));maxLines=2};root.addView(status)
        val bottom=row().apply{gravity=Gravity.CENTER;setPadding(0,dp(4),0,dp(4))}
        photo=button("Photos"){showLastPhoto()}.apply{contentDescription="Last photograph and capture history"}
        photo.isEnabled=true;bottom.addView(photo,LinearLayout.LayoutParams(0,dp(52),1f))
        shutter=button(""){if(ready){
            shutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            shutter.animate().cancel();shutter.scaleX=0.91f;shutter.scaleY=0.91f
            shutter.animate().scaleX(1f).scaleY(1f).setDuration(150L).start()
            ready=false;shutter.isEnabled=false;paintShutter(false);engine.capture(degrees)
        }}.apply{contentDescription="Capture photograph";isEnabled=false;setPadding(0,0,0,0)}
        bottom.addView(shutter,LinearLayout.LayoutParams(dp(76),dp(76)).apply{marginStart=dp(16);marginEnd=dp(16)})
        bottom.addView(lens,LinearLayout.LayoutParams(0,dp(52),1f))
        paintShutter(false)
        root.addView(bottom)
        saved=label(" ",11f,muted).apply{maxLines=2;gravity=Gravity.CENTER;setPadding(0,dp(4),0,0)};root.addView(saved)
        setDetails(false)
        preview.surfaceTextureListener=object:TextureView.SurfaceTextureListener{
            override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int){openCamera()}
            override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int){layoutPreview()}
            override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean{ready=false;clearGrade();engine.stop();return true}
            override fun onSurfaceTextureUpdated(s:SurfaceTexture){}
        }
        orientation=object:OrientationEventListener(this){
            override fun onOrientationChanged(angle:Int){if(angle!=ORIENTATION_UNKNOWN){val rounded=((angle+45)/90*90)%360;val delta=kotlin.math.abs(angle-degrees);if(minOf(delta,360-delta)>55)degrees=rounded}}
        }
        if(!permitted())requestPermissions(arrayOf(Manifest.permission.CAMERA),10)
    }
    private fun exportCaptureLog(){
        val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/json";putExtra(Intent.EXTRA_TITLE,"pro-camera-v0.13-captures.json")}
        startActivityForResult(intent,41)
    }
    @Deprecated("Platform document picker")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==41&&resultCode==RESULT_OK){
            val uri=data?.data?:return
            runCatching{contentResolver.openOutputStream(uri,"wt")?.use{it.write(CaptureLog.read(this).toString(2).toByteArray(Charsets.UTF_8))}?:error("Cannot write log")}
                .onSuccess{Toast.makeText(this,"Capture log exported",Toast.LENGTH_SHORT).show()}
                .onFailure{Toast.makeText(this,"Capture log export failed",Toast.LENGTH_SHORT).show()}
        }
    }
    private fun timeString(ns:Long?)=when{ns==null||ns<=0L->"—";ns>=1_000_000_000L->String.format(Locale.US,"%.2f s",ns/1e9);ns<=100_000_000L->"1/"+(1e9/ns).roundToInt()+" s";else->String.format(Locale.US,"%.0f ms",ns/1e6)}
    private fun describeRecord(r:JSONObject):String{
        fun field(k:String)=if(r.isNull(k))"—" else r.optString(k,"—")
        fun time(k:String)=timeString(r.optLong(k,0L).takeIf{it>0})
        val ae=when(r.optInt("actual_af_state",-1)){2,4->"Focused";1,3->"Scanning";5,6->"Not focused";else->"Unreported"}
        val wb=when(r.optInt("actual_awb_state",-1)){2,3->"Stable";1->"Adjusting";else->"Unreported"}
        return listOf(
            "Original: "+field("original_filename"),"Grade: "+field("graded_filename"),
            "Capture strategy: "+field("mode"),"Decision: "+field("decision"),"Sensor match: "+field("matched"),
            "Requested sensor change: "+field("requested_sensor_change"),"Actual sensor change: "+field("actual_sensor_change"),
            "Exposure correction (EV): "+field("requested_correction_ev"),"Regional analysis: "+field("regional_advice"),
            "Requested ISO: "+field("requested_iso"),"Requested shutter: "+time("requested_exposure_ns"),
            "ISO: "+field("actual_iso"),"Shutter: "+time("actual_exposure_ns"),
            "Focus: "+ae,"White balance: "+wb,
            "Exposure compensation index: "+field("actual_ae_compensation_index"),
            "OIS: "+when(r.optInt("actual_ois",-1)){1->"On";0->"Off";else->"Unreported"},
            "Subject: "+field("subject_mode"),"Readiness: "+field("capture_readiness"),
            "Lens state: "+field("actual_lens_state"),"Focus distance (reported): "+field("actual_focus_distance"),
            "Motion estimate: "+field("motion_proxy")+" · valid: "+field("motion_proxy_valid"),
            "Look: "+field("look_applied")+" · "+field("strength")+"%",
            "Capture: "+field("capture_ms")+" ms","Processing: "+field("processing_ms")+" ms",
            "Tone / detail engine: "+field("render_version"),"Spatial processing: "+field("spatial_rendering"),"Regional lighting: "+field("local_lighting"),
            "Shadow lift / shoulder: "+field("shadow_lift")+" / "+field("highlight_shoulder"),
            "Local contrast / noise: "+field("local_contrast")+" / "+field("noise_strength"),
            "Suggested framing (not applied): "+field("suggested_crop_ratio"),"Save status: "+field("save_status")
        ).joinToString("\n")
    }
    private fun showLastPhoto(){
        val records=CaptureLog.read(this)
        val r=lastRecord?: (0 until records.length()).reversed().mapNotNull{records.optJSONObject(it)}.firstOrNull{it.optBoolean("original_saved")}
        if(r==null){Toast.makeText(this,"Capture a photo first",Toast.LENGTH_SHORT).show();return}
        val dialog=android.app.AlertDialog.Builder(this).setTitle("Photo information").setMessage(describeRecord(r)).setPositiveButton("Close",null)
        lastUri?.let{uri->dialog.setNeutralButton("View image"){_,_->runCatching{startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{Toast.makeText(this,"No gallery viewer available",Toast.LENGTH_SHORT).show()}}}
        dialog.setNegativeButton("History"){_,_->showHistory()}
        if(r.has("original_uri")&&r.has("graded_uri"))dialog.setNeutralButton("Compare"){_,_->comparePhotos(r)}
        dialog.show()
    }
    private fun comparePhotos(r:JSONObject){
        val source=listOf("original_uri","graded_uri").map{Uri.parse(r.optString(it))}
        if(source.any{it.scheme!="content"||it.authority!="media"})return
        val layout=vertical()
        val image=ImageView(this).apply{scaleType=ImageView.ScaleType.FIT_CENTER;contentDescription="Original photograph";setBackgroundColor(Color.BLACK)}
        layout.addView(image,LinearLayout.LayoutParams(-1,dp(380)))
        val toggle=button("Show processed"){ }
        toggle.isEnabled=false;layout.addView(toggle)
        val dlg=android.app.AlertDialog.Builder(this).setTitle("Original / processed").setView(layout).setPositiveButton("Close",null).create()
        var active=true;var index=0;var pair:List<android.graphics.Bitmap>?=null
        dlg.setOnDismissListener{active=false;image.setImageDrawable(null);pair?.forEach{it.recycle()};pair=null}
        dlg.show()
        Thread{
            val decoded=mutableListOf<android.graphics.Bitmap>()
            val ok=runCatching{
                for(uri in source)decoded.add(ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){d,info,_->
                    val w=info.size.width;val h=info.size.height;val s=minOf(1.0,1200.0/maxOf(w,h))
                    d.setTargetSize(maxOf(1,(w*s).toInt()),maxOf(1,(h*s).toInt()))
                })
            }.isSuccess
            runOnUiThread{
                if(!active||isDestroyed||!ok){decoded.forEach{it.recycle()};if(active&&!isDestroyed)toggle.text="Image unavailable";return@runOnUiThread}
                pair=decoded
                image.setImageBitmap(decoded[0]);toggle.isEnabled=true
                toggle.setOnClickListener{index=1-index;image.setImageBitmap(decoded[index]);image.contentDescription=if(index==0)"Original photograph" else "Processed photograph";toggle.text=if(index==0)"Show processed" else "Show original"}
            }
        }.start()
    }
    private fun showHistory(){
        val all=CaptureLog.read(this)
        val records=(0 until all.length()).reversed().mapNotNull{all.optJSONObject(it)}.filter{it.optBoolean("original_saved")}.take(30)
        if(records.isEmpty()){Toast.makeText(this,"No saved photo records",Toast.LENGTH_SHORT).show();return}
        val labels=records.map{it.optString("original_filename","Photo")+" · "+it.optString("look_applied","Original")}
        android.app.AlertDialog.Builder(this).setTitle("Capture history").setItems(labels.toTypedArray()){_,i->
            val record=records[i]
            val dialog=android.app.AlertDialog.Builder(this).setTitle("Photo information").setMessage(describeRecord(record)).setPositiveButton("Close",null)
            if(record.has("original_uri")&&record.has("graded_uri"))dialog.setNeutralButton("Compare"){_,_->comparePhotos(record)}
            dialog.show()
        }.setNegativeButton("Close",null).show()
    }
    private fun showOptions(){
        android.app.AlertDialog.Builder(this).setTitle("Pro Camera")
            .setItems(arrayOf("Export capture log","Hardware diagnostics","Reconnect camera","Capture history",if(nativeOnly)"Enable live cinematic preview" else "Use native preview",if(detailsVisible)"Hide technical information" else "Show technical information",if(grid.visibility==View.VISIBLE)"Hide grid" else "Show grid")){_,which->
                when(which){0->exportCaptureLog();1->openDiagnostics();2->{
                    if(permitted()){
                        engine.stop{if(resumed&&!isDestroyed)openCamera()}
                    }else requestPermissions(arrayOf(Manifest.permission.CAMERA),10)
                };3->showHistory();4->{nativeOnly=!nativeOnly;clearGrade();lookCaption.text=if(nativeOnly)"Native preview · photos still graded" else "Automatic look · analysing"};5->setDetails(!detailsVisible);6->grid.visibility=if(grid.visibility==View.VISIBLE)View.INVISIBLE else View.VISIBLE}
            }.show()
    }
    private fun enumerate(){
        ids=engine.ids()
        lensIndex=lensIndex.coerceIn(0,maxOf(0,ids.lastIndex))
        lens.text=ids.getOrNull(lensIndex)?.let{engine.label(it)}?:"Lens"
        lens.isEnabled=ids.isNotEmpty()
    }
    private fun chooseLens(){
        if(ids.isEmpty())return
        android.app.AlertDialog.Builder(this).setTitle("Camera").setSingleChoiceItems(ids.map{engine.label(it)}.toTypedArray(),lensIndex){dialog,which->
            dialog.dismiss()
            if(which!=lensIndex){lensIndex=which;lens.text=engine.label(ids[which]);openCamera()}
        }.setNegativeButton("Cancel",null).show()
    }
    override fun onResume(){super.onResume();resumed=true;launchingDiagnostics=false;orientation?.enable();for(type in listOf(Sensor.TYPE_GYROSCOPE,Sensor.TYPE_GRAVITY)){sensors.getDefaultSensor(type)?.let{sensors.registerListener(imu,it,SensorManager.SENSOR_DELAY_UI)}};if(permitted()){if(ids.isEmpty())enumerate();openCamera()}}
    override fun onPause(){resumed=false;ready=false;shutter.isEnabled=false;orientation?.disable();sensors.unregisterListener(imu);speed=null;roll=null;clearGrade();engine.stop();super.onPause()}
    override fun onDestroy(){clearGrade();engine.destroy();super.onDestroy()}
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==10){if(permitted()){enumerate();openCamera()}else{status.text="Camera permission denied · Settings → Reconnect";readinessText.text=status.text}}
    }
    private fun openCamera(){
        if(!resumed||launchingDiagnostics||!permitted()||!preview.isAvailable)return
        val id=ids.getOrNull(lensIndex)?:return
        ready=false;shutter.isEnabled=false;paintShutter(false);info=null;marker.clear();readinessText.text="Analysing scene";subjectText.text="General scene";histogram.setBins(null);clearGrade();lookCaption.text="AUTO LOOK · analysing";live.text="Opening "+engine.label(id);planned.text="Waiting for meter"
        val texture=preview.surfaceTexture?:return
        engine.open(id,texture)
    }
    private fun openDiagnostics(){
        if(launchingDiagnostics)return
        launchingDiagnostics=true;ready=false;shutter.isEnabled=false;clearGrade()
        engine.stop{if(resumed&&!isDestroyed)startActivity(Intent(this,MainActivity::class.java))}
    }
    private fun layoutPreview(){
        val i=info?:return
        if(frame.width<=0||frame.height<=0)return
        // TextureView accounts for sensor orientation on portrait phones; fit the rotated aspect.
        val ratio=if(i.sensor%180==90)i.preview.height.toFloat()/i.preview.width else i.preview.width.toFloat()/i.preview.height
        val w=minOf(frame.width,(frame.height*ratio).roundToInt()).coerceAtLeast(1)
        val h=(w/ratio).roundToInt().coerceAtMost(frame.height).coerceAtLeast(1)
        val lp=cameraLayer.layoutParams as FrameLayout.LayoutParams
        if(lp.width!=w||lp.height!=h){lp.width=w;lp.height=h;cameraLayer.layoutParams=lp
            val guide=frame.getChildAt(1);guide.layoutParams=FrameLayout.LayoutParams(w,h,Gravity.CENTER);marker.layoutParams=FrameLayout.LayoutParams(w,h,Gravity.CENTER)}
        preview.setTransform(Matrix())
    }
    override fun configured(i:ProCameraEngine.Info){
        if(!resumed||launchingDiagnostics||ids.getOrNull(lensIndex)!=i.id)return
        info=i
        layoutPreview()
        saved.text=" "
    }
    override fun metering(data:ProCameraEngine.Metering){
        if(!resumed||launchingDiagnostics||info?.id!=data.cameraId)return
        val af=when(data.focusState){2,4->"focused";1,3->"scanning";5,6->"unlocked";else->"auto"}
        val wb=when(data.wbState){2,3->"stable";1->"adjusting";else->"auto"}
        val ois=when(data.oisState){1->"on";0->"off";else->"—"}
        live.text="LIVE  ISO "+(data.iso?:"—")+"  ·  "+timeString(data.exposure)+"  ·  OIS "+ois
        planned.text=data.phase+"  ·  AF "+af+"  ·  WB "+wb+(data.planned?.let{"\nPlanned still: ISO "+it.iso+" · "+timeString(it.timeNs)+" · "+it.reason}?: "\nNative capture fallback")
        val prepared=data.readiness.startsWith("Ready")
        if(ready){
            readinessText.text=if(prepared)imuHint()?:data.readiness else data.readiness;readinessText.setTextColor(if(prepared)mint else Color.rgb(232,188,112))
            paintShutter(prepared)
        }
        subjectText.text=data.subject+" · "+data.guidance+"\n"+if(data.faceMode)"Device face metadata · "+data.faceCount else "Face metadata not reported"
        marker.confirm(data.subject=="Tap subject"&&prepared&&data.tapConfirmed)
        histogram.setBins(data.scene?.bins)
        updateGrade(data)
    }
    private fun clearGrade(){
        if(Build.VERSION.SDK_INT>=33)gpu?.clear()
        pendingGrade=null;pendingVotes=0;lastGradeAt=0L
    }
    private fun updateGrade(data:ProCameraEngine.Metering){
        val now=android.os.SystemClock.elapsedRealtime()
        val name="AUTO LOOK · "+data.look.uppercase(Locale.US)+" "+data.strength+"%"
        if(Build.VERSION.SDK_INT<33||nativeOnly){
            lookCaption.text=name+"\nNative preview · photos still graded";return
        }
        if(now-thermalAt>=2000||thermalAt==0L){
            thermalAt=now
            val value=runCatching{(getSystemService(POWER_SERVICE) as android.os.PowerManager).currentThermalStatus}.getOrDefault(0)
            thermalAllowed=thermal.allow(now,value)
        }
        if(!thermalAllowed){
            clearGrade();lookCaption.text=name+"\nNative preview · thermal protection";return
        }
        val stats=data.scene?.stats
        if(data.look=="Auto"||data.strength<=0||stats==null){
            clearGrade();lookCaption.text=name+"\nAnalysing · native preview";return
        }
        val key=PreviewGrade.key(data.look,data.strength,data.lookDim,stats,data.iso)
        if(pendingGrade==key)pendingVotes=(pendingVotes+1).coerceAtMost(3)
        else{pendingGrade=key;pendingVotes=1}
        val g=gpu
        if(g==null){lookCaption.text=name+"\nNative preview · GPU unavailable";return}
        if((!g.active||pendingVotes>=3&&now-lastGradeAt>=1000)){
            lastGradeAt=now;g.update(key)
        }
        lookCaption.text=name+if(g.active)"\nLive GPU look · global tone" else "\nNative preview · GPU unavailable"
    }

    override fun state(message:String,ready:Boolean){
        if(!resumed||launchingDiagnostics)return
        status.text=message;this.ready=ready;shutter.isEnabled=ready
        paintShutter(false)
        if(!ready){readinessText.text=message;readinessText.setTextColor(muted)}else{readinessText.text="Analysing scene";readinessText.setTextColor(muted)}
    }
    override fun saved(message:String,uri:Uri?,record:JSONObject){
        if(isDestroyed)return
        saved.text=message
        if(record.optBoolean("original_saved")){lastRecord=record;lastUri=uri;photo.isEnabled=true}
    }
    private class FocusMarker(context:android.content.Context):View(context){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeWidth=resources.displayMetrics.density*2}
        private var point:Pair<Float,Float>?=null
        private var confirmed=false
        private val clearTask=Runnable{clear()}
        fun show(x:Float,y:Float){point=x to y;confirmed=false;removeCallbacks(clearTask);postDelayed(clearTask,3600);invalidate()}
        fun clear(){removeCallbacks(clearTask);point=null;confirmed=false;invalidate()}
        fun confirm(value:Boolean){if(confirmed!=value){confirmed=value;invalidate()}}
        override fun onDraw(c:Canvas){
            val p=point?:return
            val x=p.first*width;val y=p.second*height;val radius=resources.displayMetrics.density*26
            paint.color=if(confirmed)Color.rgb(142,229,196)else Color.rgb(232,188,112)
            c.drawRoundRect(x-radius,y-radius,x+radius,y+radius,8f,8f,paint)
        }
    }
    private class Histogram(context:android.content.Context):View(context){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private var bins:IntArray?=null
        fun setBins(value:IntArray?){bins=value;invalidate()}
        override fun onDraw(c:Canvas){
            super.onDraw(c);val b=bins
            paint.color=Color.LTGRAY;paint.textSize=11f*resources.displayMetrics.scaledDensity
            c.drawText(if(b==null)"NO YUV" else "LUMA",8f,height*0.25f,paint)
            if(b==null)return
            val max=(b.maxOrNull()?:1).coerceAtLeast(1)
            paint.color=Color.rgb(142,229,196)
            val dx=(width-12f)/b.size
            b.forEachIndexed{i,v->val left=6+i*dx;val bottom=height-6f;c.drawRect(left,bottom-v.toFloat()/max*(height*0.63f),left+dx.coerceAtLeast(1f),bottom,paint)}
        }
    }
    private class Guide(context:android.content.Context):View(context){
        private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.argb(95,255,255,255);strokeWidth=1f}
        override fun onDraw(c:Canvas){for(i in 1..2){val x=width*i/3f;val y=height*i/3f;c.drawLine(x,0f,x,height.toFloat(),p);c.drawLine(0f,y,width.toFloat(),y,p)}}
    }
}
