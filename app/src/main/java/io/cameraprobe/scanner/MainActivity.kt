package io.cameraprobe.scanner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

class MainActivity : Activity() {
    private lateinit var manager: CameraManager
    private lateinit var preview: TextureView
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var details: TextView
    private lateinit var spinner: Spinner
    private lateinit var rawSwitch: Switch
    private lateinit var auto: Button
    private lateinit var manual: Button
    private lateinit var retry: Button
    private lateinit var suiteButton: Button
    private lateinit var exportButton: Button
    private lateinit var clearButton: Button
    private val ui=android.os.Handler(android.os.Looper.getMainLooper())
    private data class SuiteSession(val id:String,val mode:String,val steps:List<String>)
    private var suite:List<SuiteSession> = emptyList()
    private var suiteIndex=0
    private var stepIndex=0
    private var suiteId:String?=null
    private var expectedTest:String?=null
    private var suiteActive=false
    private var controller: CameraProbe? = null
    private var generation=0
    private var closing=false
    private var resumed=false
    private var ready=false
    private var ids=listOf<String>()
    private var cameras=JSONArray()
    private var tests=JSONArray()
    private val historyFile get()=File(filesDir,"camera-probe-report.json")
    private val fg=Color.rgb(225,234,237)
    private val mint=Color.rgb(140,225,192)
    private val bg=Color.rgb(16,20,25)
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun text(s:String,sp:Float=14f)=TextView(this).apply{text=s;textSize=sp;setTextColor(fg)}
    private fun button(s:String,fn:()->Unit)=Button(this).apply{text=s;isAllCaps=false;setOnClickListener{fn()}}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun LinearLayout.addWeighted(v:View){addView(v,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))}
    private fun permitted()=checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        manager=getSystemService(CameraManager::class.java)!!
        val scroll=ScrollView(this).apply{setBackgroundColor(bg);isFillViewport=true}
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(20))}
        scroll.addView(root);setContentView(scroll)
        if(Build.VERSION.SDK_INT>=30) scroll.setOnApplyWindowInsetsListener{v,insets->
            val b=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);insets
        }
        root.addView(text("CAMERA PROBE",26f).apply{setTextColor(mint);setTypeface(typeface,android.graphics.Typeface.BOLD)})
        root.addView(text("Hardware diagnostics  •  v0.2.0\n${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}",13f))
        root.addView(text("Advertised support ≠ tested support. Test photos are temporary and never uploaded.").apply{setPadding(0,dp(10),0,dp(10))})
        spinner=Spinner(this).apply{contentDescription="Select camera ID"};root.addView(spinner)
        rawSwitch=Switch(this).apply{text="RAW session (when advertised)";setTextColor(fg)};root.addView(rawSwitch)
        preview=TextureView(this).apply{contentDescription="Live diagnostic preview"}
        root.addView(preview,LinearLayout.LayoutParams(-1,dp(300)))
        status=text("Camera permission required").apply{setTextColor(mint);setPadding(0,dp(8),0,dp(6))};root.addView(status)
        val actions=row();auto=button("Test JPEG"){capture(false)};manual=button("Test manual"){capture(true)};actions.addWeighted(auto);actions.addWeighted(manual);root.addView(actions)
        retry=button("Rescan / reopen camera"){if(permitted()){scan();restart()}else requestPermissions(arrayOf(Manifest.permission.CAMERA),10)};root.addView(retry)
        suiteButton=button("Run All Tests"){if(suiteActive)cancelSuite("Cancelled by user") else startSuite()};root.addView(suiteButton)
        val exports=row();exportButton=button("Export JSON"){export()};clearButton=button("Clear tests"){tests=JSONArray();persist();updateDetails()};exports.addWeighted(exportButton);exports.addWeighted(clearButton);root.addView(exports)
        root.addView(text("CAPABILITIES",18f).apply{setPadding(0,dp(15),0,dp(4))})
        summary=text("Not scanned");root.addView(summary)
        val expand=Switch(this).apply{text="Show detailed report / test history";setTextColor(fg)};root.addView(expand)
        details=text("").apply{typeface=android.graphics.Typeface.MONOSPACE;textSize=11f;setTextIsSelectable(true);visibility=View.GONE};root.addView(details)
        expand.setOnCheckedChangeListener{_,checked->details.visibility=if(checked)View.VISIBLE else View.GONE; if(checked)updateDetails()}
        // A previous run is retained only for the same firmware release/build.
        runCatching { val old=JSONObject(historyFile.readText());if(old.optString("build_display")==Build.DISPLAY && old.optString("model")==Build.MODEL)tests=old.optJSONArray("tests") ?: JSONArray() }
        preview.surfaceTextureListener=object:TextureView.SurfaceTextureListener{
            override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int){restart()}
            override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int){}
            override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean{if(suiteActive)cancelSuite("Preview surface lost",false);stop();return true}
            override fun onSurfaceTextureUpdated(s:SurfaceTexture){}
        }
        spinner.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){updateSummary();restart()}
            override fun onNothingSelected(p:android.widget.AdapterView<*>?){}
        }
        rawSwitch.setOnCheckedChangeListener{_,_->restart()}
        controls(false)
        if(!permitted())requestPermissions(arrayOf(Manifest.permission.CAMERA),10) else scan()
    }
    override fun onResume(){super.onResume();resumed=true;if(permitted()){if(ids.isEmpty())scan();restart()}}
    override fun onPause(){resumed=false;if(suiteActive)cancelSuite("App moved to background",false);stop();super.onPause()}
    override fun onDestroy(){stop();super.onDestroy()}
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){super.onRequestPermissionsResult(requestCode,permissions,grantResults);if(requestCode==10){if(permitted()){scan();restart()}else status.text="Camera permission denied. Tap Rescan to retry."}}
    private fun selected()=ids.getOrNull(spinner.selectedItemPosition)
    private fun scan(){
        val previous=selected();val list=runCatching{manager.cameraIdList.toList()}.getOrElse{status.text="Camera enumeration failed: ${it.message}";emptyList()}
        ids=list;cameras=JSONArray()
        val labels=ids.map{id->val c=runCatching{Capabilities.scan(manager,id)}.getOrElse{JSONObject().put("camera_id",id).put("error",it.javaClass.simpleName+": "+it.message)};cameras.put(c);"Camera $id • ${c.optString("facing","UNKNOWN")} • ${c.optString("hardware_level","UNKNOWN")}"}
        spinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,labels)
        if(previous!=null && previous in ids)spinner.setSelection(ids.indexOf(previous))
        updateSummary();persist();updateDetails()
    }
    private fun updateSummary(){
        val c=cameras.optJSONObject(spinner.selectedItemPosition)
        if(c==null){summary.text="No exposed camera selected";return}
        val streams=c.optJSONObject("streams");val jpeg=streams?.optJSONArray("JPEG")
        val max=(0 until (jpeg?.length() ?: 0)).mapNotNull{jpeg?.optJSONObject(it)}.maxByOrNull{it.optLong("width")*it.optLong("height")}
        summary.text="Camera ${c.optString("camera_id")} · ${c.optString("hardware_level")}\n"+
            "Manual sensor: ${if(c.optBoolean("manual_sensor_advertised"))"advertised" else "not advertised"}\n"+
            "RAW: ${if(c.optBoolean("raw_advertised"))"advertised" else "not advertised"}\n"+
            "ISO range: ${c.opt("iso_range") ?: "unknown"}\nShutter (ns): ${c.opt("exposure_ns_range") ?: "unknown"}\n"+
            "Largest normal JPEG: ${max?.let{"${it.optInt("width")} × ${it.optInt("height")}"} ?: "unknown"}\n"+
            "OIS modes: ${c.opt("ois_modes") ?: "unknown"}\nPhysical IDs: ${c.opt("physical_ids") ?: "unknown"}\nExtensions: ${c.opt("extensions") ?: "unknown"}\n"+
            "Recorded test events: ${tests.length()}"
    }
    private fun report()=JSONObject().put("schema_version",2).put("app_version","0.2.0").put("created_utc",Instant.now().toString())
        .put("manufacturer",Build.MANUFACTURER).put("model",Build.MODEL).put("android_release",Build.VERSION.RELEASE).put("api_level",Build.VERSION.SDK_INT)
        .put("build_display",Build.DISPLAY).put("cameras",cameras).put("tests",tests)
        .put("limitations",JSONArray(listOf("Advertised features are not proof of working capture", "Diagnostic JPEG/RAW sizes are bounded; maximum resolution capture is not tested", "Control tests compare capture metadata, not optical accuracy or color fidelity; manual focus may need settling", "Extensions and physical-only camera IDs are enumerated only", "JPEG bounds and DNG header checks are not full image quality/decode verification", "Burst test uses three JPEGs; YUV test verifies matched capture timestamp, not processing throughput")))
    private fun persist(){runCatching{val temp=File(filesDir,"report.tmp");temp.writeText(report().toString(2));if(!temp.renameTo(historyFile)){historyFile.writeText(temp.readText());temp.delete()}}}
    private fun updateDetails(){if(details.visibility==View.VISIBLE)details.text=report().toString(2);updateSummary()}
    private fun controls(allowed:Boolean){
        ready=allowed
        auto.isEnabled=allowed&&!suiteActive;manual.isEnabled=allowed&&!rawSwitch.isChecked&&!suiteActive
        auto.text=if(rawSwitch.isChecked)"Test RAW / DNG" else "Test JPEG"
        spinner.isEnabled=!suiteActive;rawSwitch.isEnabled=!suiteActive;retry.isEnabled=!suiteActive
        exportButton.isEnabled=!suiteActive;clearButton.isEnabled=!suiteActive
        suiteButton.text=if(suiteActive)"Cancel tests" else "Run All Tests"
    }
    private fun logSuite(test:String,state:String,reason:String?=null){
        val o=JSONObject().put("test",test).put("status",state).put("suite_id",suiteId).put("app_version","0.2.0")
            .put("utc",Instant.now().toString()).put("reason",reason?:JSONObject.NULL)
        tests.put(o);persist();updateDetails()
    }
    private fun startSuite(){
        if(!permitted()){requestPermissions(arrayOf(Manifest.permission.CAMERA),10);return}
        if(!resumed||!preview.isAvailable||ids.isEmpty()){status.text="Wait for camera preview before starting";return}
        if(suiteActive)return
        suite=ids.flatMap { id -> listOf(
            SuiteSession(id,"JPEG",listOf("AUTO_JPEG","MANUAL_ISO_SHUTTER","MANUAL_SAMPLE_1","MANUAL_SAMPLE_2","MANUAL_SAMPLE_3","OIS_ON","FOCUS_INFINITY","FOCUS_NEAR","MANUAL_WB","TONE_CURVE","BURST_3","AUTO_REPEAT_1","AUTO_REPEAT_2","AUTO_REPEAT_3")),
            SuiteSession(id,"RAW",listOf("RAW_DNG")),
            SuiteSession(id,"ANALYSIS",listOf("YUV_JPEG_CONCURRENT"))
        ) }
        suiteIndex=0;stepIndex=0;expectedTest=null;suiteId=java.util.UUID.randomUUID().toString();suiteActive=true
        logSuite("SUITE","STARTED")
        controls(false);restart()
    }
    private fun cancelSuite(reason:String, reopen:Boolean=true){
        if(!suiteActive)return
        logSuite("SUITE","CANCELLED",reason)
        suiteActive=false;expectedTest=null;suiteId=null;controls(false)
        if(reopen)restart()
    }
    private fun advanceSession(){
        if(!suiteActive)return
        expectedTest=null;suiteIndex++;stepIndex=0
        if(suiteIndex>=suite.size){
            logSuite("SUITE","COMPLETED","Completed sequence; individual results may be failed, unsupported or unverified")
            suiteActive=false;suiteId=null;controls(false);restart();status.text="All tests finished. Export JSON."
        }else restart()
    }
    private fun scheduleStep(gen:Int,delay:Long){
        ui.postDelayed({
            if(!suiteActive||generation!=gen||!resumed||!ready)return@postDelayed
            val job=suite.getOrNull(suiteIndex)?:return@postDelayed
            if(stepIndex>=job.steps.size){advanceSession();return@postDelayed}
            if(expectedTest!=null)return@postDelayed
            val test=job.steps[stepIndex];expectedTest=test
            status.text="Camera "+job.id+" · "+job.mode+" · "+(suiteIndex+1)+"/"+suite.size+" · "+(stepIndex+1)+"/"+job.steps.size+" · "+test
            val sample=if(test.startsWith("MANUAL_SAMPLE_"))test.last().digitToInt() else 0
            controller?.capture(test=="MANUAL_ISO_SHUTTER"||sample>0,test,sample)
        },delay)
    }
    private fun stop(){generation++;controls(false);val old=controller;controller=null;if(old!=null){closing=true;old.stop{runOnUiThread{closing=false;if(resumed&&!isDestroyed)restart()}}}}
    private fun restart(){
        if(controller!=null){stop();return}
        controls(false)
        if(closing||!resumed||!permitted()||!preview.isAvailable||isDestroyed)return
        val job=if(suiteActive)suite.getOrNull(suiteIndex) else null
        val id=job?.id ?: selected() ?: return;val texture=preview.surfaceTexture ?: return;val gen=++generation
        val raw=job?.let{it.mode=="RAW"} ?: rawSwitch.isChecked
        val analysis=job?.mode=="ANALYSIS"
        status.text="Opening camera $id…"
        controller=CameraProbe(this,id,texture,raw,{message,result->runOnUiThread{
            if(gen!=generation||isDestroyed)return@runOnUiThread
            status.text=message
            if(message.startsWith("READY"))controls(true)
            else if(message.startsWith("Capturing"))controls(false)
            else if(result!=null){controls(!result.optString("test").startsWith("PREVIEW_") && message.startsWith("Test:"))}
            if(result!=null){
                result.put("utc",Instant.now().toString()).put("app_version","0.2.0")
                if(suiteActive)result.put("suite_id",suiteId).put("session_mode",job?.mode)
                tests.put(result);persist();updateDetails()
            }
            if(suiteActive){
                val test=result?.optString("test")
                val state=result?.optString("status")
                if(message.startsWith("READY"))scheduleStep(gen,1200L)
                else if(test?.startsWith("PREVIEW_")==true && state!="CONFIGURED"){advanceSession()}
                else if(test!=null && test==expectedTest){
                    expectedTest=null;stepIndex++
                    scheduleStep(gen,650L)
                }
            }
        }},analysis)
        controller!!.start()
    }
    private fun capture(isManual:Boolean){if(ready&&!suiteActive){controls(false);controller?.capture(isManual)}}
    private fun export(){val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/json";putExtra(Intent.EXTRA_TITLE,"camera-probe-v0.2-report.json")};startActivityForResult(intent,20)}
    @Deprecated("Activity result API is adequate for this dependency-free diagnostic")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==20&&resultCode==RESULT_OK){val uri=data?.data ?: return;runCatching{contentResolver.openOutputStream(uri,"wt")?.use{it.write(report().toString(2).toByteArray(Charsets.UTF_8))} ?: error("Cannot open destination")}.onSuccess{Toast.makeText(this,"JSON report saved",Toast.LENGTH_LONG).show()}.onFailure{Toast.makeText(this,"Export failed: ${it.message}",Toast.LENGTH_LONG).show()}}}
}
