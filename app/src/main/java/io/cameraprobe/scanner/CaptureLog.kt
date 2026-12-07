package io.cameraprobe.scanner
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Bounded, app-private diagnostic records. Export is explicit, no image bytes or location. */
object CaptureLog {
    private fun file(c:Context)=File(c.filesDir,"pro-capture-log.json")
    @Synchronized fun read(c:Context):JSONArray=runCatching{JSONArray(file(c).readText())}.getOrDefault(JSONArray())
    @Synchronized fun append(c:Context,item:JSONObject){
        val old=read(c);val next=JSONArray()
        for(i in maxOf(0,old.length()-199) until old.length())next.put(old.opt(i))
        next.put(item)
        val tmp=File(c.filesDir,"pro-capture-log.tmp");tmp.writeText(next.toString(2))
        if(!tmp.renameTo(file(c))){file(c).writeText(tmp.readText());tmp.delete()}
    }
}
