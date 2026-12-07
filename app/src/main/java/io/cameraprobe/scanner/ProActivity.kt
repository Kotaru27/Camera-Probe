package io.cameraprobe.scanner

import android.Manifest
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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.OrientationEventListener
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.widget.*
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Portrait camera foundation; diagnostics remain a separate, unchanged activity. */
class ProActivity:Activity(),ProCameraEngine.Listener {
    private val baseColor=Color.rgb(13,16,19)
    private val panel=Color.rgb(25,30,34)
    private val mint=Color.rgb(142,229,196)
    private val white=Color.rgb(237,240,241)
    private val muted=Color.rgb(166,179,183)
    private lateinit var engine:ProCameraEngine
    private lateinit var preview:TextureView
    private lateinit var frame:FrameLayout
    private lateinit var histogram:Histogram
    private lateinit var status:TextView
    private lateinit var live:TextView
    private lateinit var planned:TextView
    private lateinit var saved:TextView
    private lateinit var lens:Spinner
    private lateinit var shutter:Button
    private lateinit var photo:Button
    private lateinit var diagnostics:Button
    private lateinit var auto:Button
    private lateinit var adaptive:Button
    private lateinit var manual:Button
    private lateinit var advanced:LinearLayout
    private lateinit var exposureControls:LinearLayout
    private lateinit var evControl:LinearLayout
    private lateinit var isoSeek:SeekBar
    private lateinit var timeSeek:SeekBar
    private lateinit var focusSeek:SeekBar
    private lateinit var evSeek:SeekBar
    private lateinit var isoLabel:TextView
    private lateinit var timeLabel:TextView
    private lateinit var focusLabel:TextView
    private lateinit var evLabel:TextView
    private lateinit var focusSwitch:Switch
    private lateinit var oisSwitch:Switch
    private lateinit var wb:Spinner
    private var wbValues=intArrayOf(1)
    private var ids=listOf<String>()
    private var info:ProCameraEngine.Info?=null
    private var settings=ProCameraEngine.Settings()
    private var lastUri:Uri?=null
    private var resumed=false
    private var launchingDiagnostics=false
    private var ready=false
    private var changing=false
    private var degrees=0
    private var orientation:OrientationEventListener?=null
    private fun dp(x:Int)=(x*resources.displayMetrics.density+0.5f).toInt()
    private fun shape(color:Int,radius:Int=12,stroke:Int?=null)=GradientDrawable().apply{setColor(color);cornerRadius=dp(radius).toFloat();stroke?.let{setStroke(dp(1),it)}}
    private fun label(s:String,size:Float=13f,color:Int=white)=TextView(this).apply{text=s;textSize=size;setTextColor(color);includeFontPadding=false}
    private fun button(s:String,action:()->Unit)=Button(this).apply{
        text=s;isAllCaps=false;textSize=13f;setTextColor(white);minHeight=dp(44);minimumHeight=dp(44);setPadding(dp(9),dp(6),dp(9),dp(6))
        background=shape(panel);setOnClickListener{action()}
    }
    private fun vertical()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun LinearLayout.weighted(v:View,w:Float=1f){addView(v,LinearLayout.LayoutParams(0,dp(46),w).apply{marginEnd=dp(4)})}
    private fun permitted()=checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        engine=ProCameraEngine(this,this)
        val root=vertical().apply{setBackgroundColor(baseColor);setPadding(dp(12),dp(8),dp(12),dp(8))}
        setContentView(root)
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,insets->
            val b=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left+dp(12),b.top+dp(8),b.right+dp(12),b.bottom+dp(8));insets
        }
        val header=row()
        header.addView(vertical().apply{
            addView(label("PRO CAMERA",21f).apply{setTypeface(typeface,Typeface.BOLD);letterSpacing=0.08f})
            addView(label("CINEMA  /  0.4",10f,mint).apply{letterSpacing=0.12f})
        },LinearLayout.LayoutParams(0,dp(48),1f))
        diagnostics=button("Diagnostics"){openDiagnostics()};header.addView(diagnostics,LinearLayout.LayoutParams(dp(112),dp(44)))
        root.addView(header)
        val top=row()
        lens=Spinner(this).apply{contentDescription="Select camera";minimumHeight=dp(44)}
        top.addView(lens,LinearLayout.LayoutParams(0,dp(44),1f))
        top.addView(button("Reopen"){if(permitted())openCamera()else requestPermissions(arrayOf(Manifest.permission.CAMERA),10)},LinearLayout.LayoutParams(dp(88),dp(44)))
        root.addView(top)
        frame=FrameLayout(this).apply{setBackgroundColor(Color.BLACK);clipChildren=true}
        preview=TextureView(this).apply{contentDescription="Live camera viewfinder"}
        frame.addView(preview,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        val grid=Guide(this)
        frame.addView(grid,FrameLayout.LayoutParams(-1,-1,Gravity.CENTER))
        histogram=Histogram(this).apply{contentDescription="Live luminance histogram";setBackground(shape(Color.argb(175,13,16,19),8))}
        frame.addView(histogram,FrameLayout.LayoutParams(dp(112),dp(60),Gravity.TOP or Gravity.END).apply{topMargin=dp(8);marginEnd=dp(8)})
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f))
        frame.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->layoutPreview()}
        live=label("Waiting for camera",12f,white).apply{setPadding(0,dp(7),0,dp(3))}
        planned=label("Adaptive exposure · waiting for meter",12f,mint)
        root.addView(live);root.addView(planned)
        val modes=row()
        auto=button("Auto"){setMode("Auto")};adaptive=button("Adaptive"){setMode("Adaptive")};manual=button("Manual"){setMode("Manual")}
        modes.weighted(auto);modes.weighted(adaptive);modes.weighted(manual)
        root.addView(modes)
        val scroller=ScrollView(this).apply{isFillViewport=false;isVerticalScrollBarEnabled=false}
        val settingsArea=vertical().apply{setPadding(0,dp(5),0,dp(5))}
        scroller.addView(settingsArea)
        exposureControls=vertical()
        isoLabel=label("ISO 100");isoSeek=seek{p->val l=info?.limits?:return@seek;val value=logValue(l.isoMin.toDouble(),l.isoMax.toDouble(),p).roundToInt();settings=settings.copy(iso=value);applySettings()}
        timeLabel=label("Shutter 1/120 s");timeSeek=seek{p->val l=info?.limits?:return@seek;settings=settings.copy(timeNs=logValue(l.timeMin.toDouble(),l.timeMax.toDouble(),p).toLong());applySettings()}
        exposureControls.addView(isoLabel);exposureControls.addView(isoSeek);exposureControls.addView(timeLabel);exposureControls.addView(timeSeek);settingsArea.addView(exposureControls)
        evControl=vertical()
        evLabel=label("Exposure compensation 0.0 EV")
        evSeek=seek{p->settings=settings.copy(ev=(p-50)*0.04);applySettings()}
        evControl.addView(evLabel);evControl.addView(evSeek);settingsArea.addView(evControl)
        advanced=vertical().apply{visibility=View.GONE}
        focusSwitch=Switch(this).apply{text="Manual focus";setTextColor(white);setOnCheckedChangeListener{_,on->if(!changing){settings=settings.copy(focus=if(on)(info?.focusMax?:0f)*focusSeek.progress/100f else null);applySettings()}}}
        focusLabel=label("Focus · auto",12f,muted)
        focusSeek=seek{p->if(focusSwitch.isChecked){settings=settings.copy(focus=(info?.focusMax?:0f)*p/100f);applySettings()}}
        advanced.addView(focusSwitch);advanced.addView(focusLabel);advanced.addView(focusSeek)
        val wbRow=row();wbRow.addView(label("White balance",13f),LinearLayout.LayoutParams(0,dp(44),1f))
        wb=Spinner(this).apply{contentDescription="White balance preset"}
        wbRow.addView(wb,LinearLayout.LayoutParams(0,dp(44),1f));advanced.addView(wbRow)
        wb.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:AdapterView<*>?,v:View?,position:Int,id:Long){if(!changing){settings=settings.copy(wb=wbValues.getOrElse(position){1});applySettings()}}
            override fun onNothingSelected(p:AdapterView<*>?){}
        }
        oisSwitch=Switch(this).apply{text="Optical stabilization";setTextColor(white);setOnCheckedChangeListener{_,on->if(!changing){settings=settings.copy(ois=on);applySettings()}}}
        advanced.addView(oisSwitch);settingsArea.addView(advanced)
        val lookRow=row()
        lookRow.addView(label("Photo look",13f),LinearLayout.LayoutParams(0,dp(44),1f))
        val lookSpinner=Spinner(this).apply{contentDescription="Select cinematic photo look"}
        lookSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,CinemaColor.profiles)
        lookSpinner.setSelection(CinemaColor.profiles.indexOf(settings.look))
        lookRow.addView(lookSpinner,LinearLayout.LayoutParams(0,dp(44),1f));settingsArea.addView(lookRow)
        val strengthLabel=label("Look strength  65%")
        val strengthSeek=seek{p->settings=settings.copy(strength=p);strengthLabel.text="Look strength  "+p+"%";applySettings()}.apply{progress=settings.strength;contentDescription="Cinematic look strength"}
        settingsArea.addView(strengthLabel);settingsArea.addView(strengthSeek)
        lookSpinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:AdapterView<*>?,v:View?,position:Int,id:Long){
                settings=settings.copy(look=CinemaColor.profiles[position]);strengthSeek.isEnabled=settings.look!="Off";applySettings()
            }
            override fun onNothingSelected(p:AdapterView<*>?){}
        }
        settingsArea.addView(label("Looks are applied after capture. The original is always saved.",11f,muted))
        settingsArea.addView(button("Export capture log"){exportCaptureLog()})
        settingsArea.addView(button("Focus / WB / OIS"){advanced.visibility=if(advanced.visibility==View.VISIBLE)View.GONE else View.VISIBLE})
        val height=if(resources.displayMetrics.heightPixels/resources.displayMetrics.density<720)124 else 158
        root.addView(scroller,LinearLayout.LayoutParams(-1,dp(height)))
        status=label("Opening…",12f,mint).apply{setPadding(0,dp(4),0,dp(5));maxLines=2};root.addView(status)
        val bottom=row()
        photo=button("Last photo"){lastUri?.let{uri->runCatching{startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{Toast.makeText(this,"No gallery viewer available",Toast.LENGTH_SHORT).show()}}}
        photo.isEnabled=false;bottom.addView(photo,LinearLayout.LayoutParams(0,dp(52),1f))
        shutter=button("Capture"){if(ready){ready=false;shutter.isEnabled=false;engine.capture(degrees)}}.apply{
            textSize=15f;setTextColor(baseColor);setTypeface(typeface,Typeface.BOLD);background=shape(mint,30);isEnabled=false
        }
        bottom.addView(shutter,LinearLayout.LayoutParams(dp(114),dp(58)).apply{marginStart=dp(8);marginEnd=dp(8)})
        bottom.addView(button("Grid"){grid.visibility=if(grid.visibility==View.VISIBLE)View.INVISIBLE else View.VISIBLE},LinearLayout.LayoutParams(0,dp(52),1f))
        root.addView(bottom)
        saved=label("Photos → DCIM/ProCamera",11f,muted).apply{maxLines=2;setPadding(0,dp(5),0,0)};root.addView(saved)
        preview.surfaceTextureListener=object:TextureView.SurfaceTextureListener{
            override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int){openCamera()}
            override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int){layoutPreview()}
            override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean{ready=false;engine.stop();return true}
            override fun onSurfaceTextureUpdated(s:SurfaceTexture){}
        }
        orientation=object:OrientationEventListener(this){
            override fun onOrientationChanged(angle:Int){if(angle!=ORIENTATION_UNKNOWN){val rounded=((angle+45)/90*90)%360;val delta=kotlin.math.abs(angle-degrees);if(minOf(delta,360-delta)>55)degrees=rounded}}
        }
        lens.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:AdapterView<*>?,v:View?,position:Int,id:Long){if(!changing)openCamera()}
            override fun onNothingSelected(p:AdapterView<*>?){}
        }
        refreshControls()
        if(!permitted())requestPermissions(arrayOf(Manifest.permission.CAMERA),10)
    }
    private fun exportCaptureLog(){
        val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/json";putExtra(Intent.EXTRA_TITLE,"pro-camera-v0.4-captures.json")}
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
    private fun seek(action:(Int)->Unit)=SeekBar(this).apply{
        max=100;progress=50;contentDescription="Adjust setting"
        setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(s:SeekBar,p:Int,fromUser:Boolean){if(fromUser&&!changing)action(p)}
            override fun onStartTrackingTouch(s:SeekBar){}
            override fun onStopTrackingTouch(s:SeekBar){}
        })
    }
    private fun logValue(lo:Double,hi:Double,p:Int)=lo*(hi/lo).pow(p/100.0)
    private fun logPosition(lo:Double,hi:Double,v:Double)=if(hi<=lo)0 else (100*ln(v.coerceIn(lo,hi)/lo)/ln(hi/lo)).roundToInt().coerceIn(0,100)
    private fun timeString(ns:Long?)=when{ns==null||ns<=0L->"—";ns>=1_000_000_000L->String.format(Locale.US,"%.2f s",ns/1e9);ns<=100_000_000L->"1/"+(1e9/ns).roundToInt()+" s";else->String.format(Locale.US,"%.0f ms",ns/1e6)}
    private fun setMode(mode:String){
        if(mode!="Auto"&&info?.limits==null)return
        settings=settings.copy(mode=mode)
        applySettings()
    }
    private fun applySettings(){refreshControls();engine.update(settings)}
    private fun refreshControls(){
        changing=true
        try{
            listOf(auto to "Auto",adaptive to "Adaptive",manual to "Manual").forEach{(b,m)->
                b.background=shape(if(settings.mode==m)mint else panel);b.setTextColor(if(settings.mode==m)baseColor else white)
            }
            val limits=info?.limits
            manual.isEnabled=limits!=null;adaptive.isEnabled=limits!=null
            exposureControls.visibility=if(settings.mode=="Manual"&&limits!=null)View.VISIBLE else View.GONE
            evControl.visibility=if(settings.mode=="Manual")View.GONE else View.VISIBLE
            isoLabel.text="ISO  "+settings.iso
            timeLabel.text="Shutter  "+timeString(settings.timeNs)
            evLabel.text=String.format(Locale.US,"Exposure compensation  %+.1f EV",settings.ev)
            evSeek.progress=(50+settings.ev/0.04).roundToInt().coerceIn(0,100)
            if(limits!=null){
                isoSeek.progress=logPosition(limits.isoMin.toDouble(),limits.isoMax.toDouble(),settings.iso.toDouble())
                timeSeek.progress=logPosition(limits.timeMin.toDouble(),limits.timeMax.toDouble(),settings.timeNs.toDouble())
            }
            val focusMax=info?.focusMax?:0f
            focusSwitch.isEnabled=focusMax>0;focusSwitch.isChecked=settings.focus!=null
            focusSeek.isEnabled=focusMax>0&&settings.focus!=null
            focusLabel.text=settings.focus?.let{String.format(Locale.US,"Focus  %.2f diopters",it)}?:"Focus · auto"
            if(focusMax>0)focusSeek.progress=((settings.focus?:focusMax/2)/focusMax*100).roundToInt().coerceIn(0,100)
            oisSwitch.isEnabled=info?.ois==true;oisSwitch.isChecked=settings.ois&&info?.ois==true
        }finally{changing=false}
    }
    private fun enumerate(){
        ids=engine.ids()
        changing=true
        lens.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,ids.map{engine.label(it)})
        changing=false
    }
    override fun onResume(){super.onResume();resumed=true;launchingDiagnostics=false;orientation?.enable();if(permitted()){if(ids.isEmpty())enumerate();openCamera()}}
    override fun onPause(){resumed=false;ready=false;shutter.isEnabled=false;orientation?.disable();engine.stop();super.onPause()}
    override fun onDestroy(){engine.destroy();super.onDestroy()}
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==10){if(permitted()){enumerate();openCamera()}else status.text="Camera permission denied · tap Reopen"}
    }
    private fun openCamera(){
        if(!resumed||launchingDiagnostics||!permitted()||!preview.isAvailable)return
        val id=ids.getOrNull(lens.selectedItemPosition)?:return
        ready=false;shutter.isEnabled=false;info=null;histogram.setBins(null);live.text="Opening "+engine.label(id);planned.text="Waiting for meter"
        val texture=preview.surfaceTexture?:return
        engine.open(id,texture)
    }
    private fun openDiagnostics(){
        if(launchingDiagnostics)return
        launchingDiagnostics=true;ready=false;shutter.isEnabled=false
        engine.stop{if(resumed&&!isDestroyed)startActivity(Intent(this,MainActivity::class.java))}
    }
    private fun layoutPreview(){
        val i=info?:return
        if(frame.width<=0||frame.height<=0)return
        // TextureView accounts for sensor orientation on portrait phones; fit the rotated aspect.
        val ratio=if(i.sensor%180==90)i.preview.height.toFloat()/i.preview.width else i.preview.width.toFloat()/i.preview.height
        val w=minOf(frame.width,(frame.height*ratio).roundToInt()).coerceAtLeast(1)
        val h=(w/ratio).roundToInt().coerceAtMost(frame.height).coerceAtLeast(1)
        val lp=preview.layoutParams as FrameLayout.LayoutParams
        if(lp.width!=w||lp.height!=h){lp.width=w;lp.height=h;preview.layoutParams=lp
            val guide=frame.getChildAt(1);guide.layoutParams=FrameLayout.LayoutParams(w,h,Gravity.CENTER)}
        preview.setTransform(Matrix())
    }
    override fun configured(i:ProCameraEngine.Info){
        if(!resumed||launchingDiagnostics||ids.getOrNull(lens.selectedItemPosition)!=i.id)return
        info=i
        val l=i.limits
        settings=settings.copy(mode=if(l==null)"Auto" else settings.mode,iso=l?.let{settings.iso.coerceIn(it.isoMin,it.isoMax)}?:settings.iso,
            timeNs=l?.let{settings.timeNs.coerceIn(it.timeMin,it.timeMax)}?:settings.timeNs,focus=null,wb=1,ois=i.ois)
        wbValues=i.wbModes.filter{it in 1..8}.distinct().toIntArray().let{if(it.isEmpty())intArrayOf(1)else it}
        changing=true
        wb.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,wbValues.map{when(it){1->"Auto";2->"Incandescent";3->"Fluorescent";4->"Warm fluorescent";5->"Daylight";6->"Cloudy";7->"Twilight";8->"Shade";else->"Auto"}})
        wb.setSelection(wbValues.indexOf(1).coerceAtLeast(0));changing=false
        layoutPreview();applySettings()
        saved.text="JPEG "+i.output.width+" × "+i.output.height+" · DCIM/ProCamera"
    }
    override fun metering(data:ProCameraEngine.Metering){
        if(!resumed||launchingDiagnostics)return
        live.text="LIVE AE  ISO "+(data.iso?:"—")+"  ·  "+timeString(data.exposure)+"  ·  "+(data.focus?.let{String.format(Locale.US,"%.1f D",it)}?:"—")
        val p=data.planned
        planned.text=if(p!=null)settings.mode.uppercase()+"  ISO "+p.iso+"  ·  "+timeString(p.timeNs)+"  ·  "+p.reason else if(settings.mode=="Adaptive")"ADAPTIVE  ·  Auto AE fallback / metering" else settings.mode.uppercase()+"  ·  Auto exposure"
        histogram.setBins(data.scene?.bins)
    }
    override fun state(message:String,ready:Boolean){
        if(!resumed||launchingDiagnostics)return
        status.text=message;this.ready=ready;shutter.isEnabled=ready
    }
    override fun saved(message:String,uri:Uri?){
        if(isDestroyed)return
        saved.text=message
        if(uri!=null){lastUri=uri;photo.isEnabled=true}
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
