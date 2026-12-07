package io.cameraprobe.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File

/** Work off the camera thread; one bounded bitmap, one pixel row, no photo uploads. */
object CinemaProcessor {
    data class Output(val bytes:ByteArray,val profile:String,val stats:CinemaColor.Stats)
    fun process(ctx:Context,source:ByteArray,requested:String,strength:Int,dimOverride:Boolean?=null):Output? {
        if(requested=="Off"||strength<=0)return null
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(source,0,source.size,bounds)
        require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=16_000_000L){"Image exceeds processing budget"}
        val options=BitmapFactory.Options().apply{inMutable=true;inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)}
        val bitmap=BitmapFactory.decodeByteArray(source,0,source.size,options)?:error("JPEG decode failed")
        try{
            val width=bitmap.width;val height=bitmap.height
            val row=IntArray(width)
            var n=0;var sum=0.0;var shadow=0;var high=0;var foliage=0;var blue=0
            val stride=maxOf(1,minOf(width,height)/96)
            for(y in 0 until height step stride){
                bitmap.getPixels(row,0,width,0,y,width,1)
                for(x in 0 until width step stride){
                    val p=row[x];val r=(p shr 16) and 255;val g=(p shr 8) and 255;val b=p and 255
                    val l=(0.2126*r+0.7152*g+0.0722*b)/255
                    n++;sum+=l;if(l<0.12)shadow++;if(l>0.96)high++
                    if(g>r+15&&g>b+12)foliage++
                    if(b>r+20&&b>g+8)blue++
                }
            }
            val stats=CinemaColor.Stats(sum/n,shadow.toDouble()/n,high.toDouble()/n,foliage.toDouble()/n,blue.toDouble()/n)
            val profile=if(requested=="Auto")CinemaColor.select(stats)else requested
            val lut=CinemaColor.Lut(profile,strength,dimOverride?: (stats.mean<0.33))
            for(y in 0 until height){
                bitmap.getPixels(row,0,width,0,y,width,1)
                for(x in row.indices)row[x]=lut.apply(row[x])
                bitmap.setPixels(row,0,width,0,y,width,1)
            }
            val temp=File.createTempFile("grade-",".jpg",ctx.cacheDir)
            try{
                temp.outputStream().use{require(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)){"JPEG encode failed"}}
                // Copy only orientation and capture provenance, never GPS or private maker notes.
                val from=ExifInterface(ByteArrayInputStream(source));val to=ExifInterface(temp.absolutePath)
                for(tag in listOf(ExifInterface.TAG_ORIENTATION,ExifInterface.TAG_DATETIME_ORIGINAL,ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_ISO_SPEED_RATINGS,ExifInterface.TAG_F_NUMBER,ExifInterface.TAG_FOCAL_LENGTH)){
                    from.getAttribute(tag)?.let{to.setAttribute(tag,it)}
                }
                to.saveAttributes()
                return Output(temp.readBytes(),profile,stats)
            }finally{temp.delete()}
        }finally{bitmap.recycle()}
    }
}
