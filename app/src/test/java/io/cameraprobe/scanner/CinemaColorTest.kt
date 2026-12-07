package io.cameraprobe.scanner
import org.junit.Test
import org.junit.Assert.*

class CinemaColorTest {
    @Test fun identityExact(){
        val off=CinemaColor.Lut("Off",100,false)
        val zero=CinemaColor.Lut("Film",0,true)
        for(p in listOf(0xff000000.toInt(),0xffffffff.toInt(),0xff123456.toInt(),0xffff0000.toInt(),0xff00ff00.toInt(),0xff0000ff.toInt())){
            assertEquals(p,off.apply(p));assertEquals(p,zero.apply(p))
        }
    }
    @Test fun grayNeutralAndMonotone(){
        for(name in CinemaColor.profiles.filter{it!="Off"&&it!="Auto"}){
            val lut=CinemaColor.Lut(name,100,true);var previous=-1
            for(v in 0..255){
                val p=lut.apply(0xff000000.toInt() or (v shl 16) or (v shl 8) or v)
                val r=(p shr 16) and 255;val g=(p shr 8) and 255;val b=p and 255
                assertTrue(kotlin.math.abs(r-g)<=1 && kotlin.math.abs(g-b)<=1);assertTrue(r>=previous);previous=r
            }
            assertEquals(0,lut.apply(0xff000000.toInt()) and 0xffffff)
            assertEquals(0xffffff,lut.apply(-1) and 0xffffff)
        }
    }
    @Test fun monochromeNeutral(){
        val lut=CinemaColor.Lut("Monochrome",100,false)
        for(p in listOf(0xffff0000.toInt(),0xff00ff00.toInt(),0xff0000ff.toInt(),0xff314b7a.toInt())){
            val v=lut.apply(p);assertEquals((v shr 16) and 255,(v shr 8) and 255);assertEquals((v shr 8) and 255,v and 255)
        }
    }
    @Test fun automaticSelection(){
        assertEquals("Natural",CinemaColor.select(CinemaColor.Stats(0.2,0.3,0.0,0.0,0.0)))
        assertEquals("Film",CinemaColor.select(CinemaColor.Stats(0.6,0.1,0.06,0.0,0.0)))
        assertEquals("Landscape",CinemaColor.select(CinemaColor.Stats(0.5,0.1,0.0,0.4,0.0)))
        assertEquals("Cinematic",CinemaColor.select(CinemaColor.Stats(0.5,0.1,0.0,0.0,0.0)))
    }
    @Test fun invalidProfileRejected(){try{CinemaColor.Lut("Auto",65,false);fail("Auto must resolve before LUT generation")}catch(expected:IllegalArgumentException){}}
}
