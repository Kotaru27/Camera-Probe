package io.cameraprobe.scanner
import org.junit.Test
import org.junit.Assert.*

class AutoPreviewPolicyTest {
    @Test fun requiresStableConvergedBaseline(){
        assertFalse(AutoPreviewPolicy.canApply(100,true,true))
        assertFalse(AutoPreviewPolicy.canApply(1000,false,true))
        assertFalse(AutoPreviewPolicy.canApply(1000,true,false))
        assertTrue(AutoPreviewPolicy.canApply(1000,true,true))
    }
    @Test fun doesNotPumpDuringSettling(){
        assertFalse(AutoPreviewPolicy.shouldRemeter(200,0.3,0.8,0.4,false))
    }
    @Test fun remetersOnLightingMotionAndExpiry(){
        assertTrue(AutoPreviewPolicy.shouldRemeter(1000,0.3,0.6,0.0,true))
        assertTrue(AutoPreviewPolicy.shouldRemeter(1000,0.3,0.3,0.2,true))
        assertTrue(AutoPreviewPolicy.shouldRemeter(4000,0.3,0.3,0.0,true))
        assertTrue(AutoPreviewPolicy.shouldRemeter(1000,0.3,null,null,false))
        assertFalse(AutoPreviewPolicy.shouldRemeter(1000,0.3,0.31,0.02,true))
    }
    @Test fun actualMetadataNotPredicted(){
        val p=ProExposure.Decision(100,10000000,33333333,"test")
        assertEquals(true,AutoPreviewPolicy.matches(p,104,10100000))
        assertEquals(false,AutoPreviewPolicy.matches(p,200,10000000))
        assertNull(AutoPreviewPolicy.matches(p,null,10000000))
    }
    @Test fun strengthAutomatic(){
        assertEquals(45,AutoPreviewPolicy.strength(CinemaColor.Stats(0.2,0.3,0.0,0.0,0.0)))
        assertEquals(55,AutoPreviewPolicy.strength(CinemaColor.Stats(0.5,0.2,0.05,0.0,0.0)))
        assertEquals(65,AutoPreviewPolicy.strength(CinemaColor.Stats(0.5,0.1,0.0,0.4,0.0)))
    }
}
