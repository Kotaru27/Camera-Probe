package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test

class PreviewGradeTest {
    @Test fun sharedToneAndAtlas(){
        val s=CinemaColor.Stats(0.42,0.23,0.04,0.1,0.1)
        val k=PreviewGrade.key("Cinematic",60,false,s,100)
        val p=PhotoRender.plan(s,100,60,"Cinematic",false)
        assertArrayEquals(PhotoRender.tone(p),PreviewGrade.tone(k))
        val atlas=PreviewGrade.cube(k)
        assertEquals(4913,atlas.size)
        assertEquals(0xff000000.toInt(),atlas.first());assertEquals(-1,atlas.last())
        for(i in 0..16){
            val p=atlas[i*289+i*17+i]
            assertEquals((p ushr 16) and 255,(p ushr 8) and 255)
            assertEquals((p ushr 8) and 255,p and 255)
        }
    }
    @Test fun atlasIdentity(){
        val a=CinemaColor.Lut("Off",0,false).atlas()
        assertEquals(0xffff0000.toInt(),a[16*289])
        assertEquals(0xff00ff00.toInt(),a[16*17])
        assertEquals(0xff0000ff.toInt(),a[16])
    }
    @Test fun thermalHysteresis(){
        val g=PreviewGrade.ThermalGate()
        assertTrue(g.allow(0,0));assertFalse(g.allow(1,3))
        assertFalse(g.allow(1000,1));assertFalse(g.allow(10000,1))
        assertFalse(g.allow(11000,2));assertFalse(g.allow(12000,1))
        assertTrue(g.allow(22000,1))
    }
    @Test fun foliageSelectionShared(){
        val s=CinemaColor.Stats(0.53,0.1,0.005,0.24,0.01)
        assertEquals("Landscape",AutoPreviewPolicy.chooseLook(s).profile)
        assertEquals(AutoPreviewPolicy.chooseLook(s).profile,CinemaColor.select(s))
    }
}
