package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test
class CaptureQualityTest {
    @Test fun movingLensNotReady(){
        assertEquals("Focusing",CaptureQuality.hint(false,2,true,1f,10f,1_000_000L,0.0))
    }
    @Test fun nearLimitIsAdvisoryOnlyWhenUnfocused(){
        assertEquals("Try moving a little farther away",CaptureQuality.hint(false,6,false,9.5f,10f,1_000_000L,0.0))
        assertNull(CaptureQuality.hint(false,2,false,9.5f,10f,1_000_000L,0.0))
        assertNull(CaptureQuality.hint(true,6,false,9.5f,10f,1_000_000L,0.0))
        assertNull(CaptureQuality.hint(false,6,false,9.5f,null,1_000_000L,0.0))
    }
    @Test fun motionRiskNeedsExposureAndEvidence(){
        assertEquals("Hold steady · motion detected",CaptureQuality.hint(false,2,false,null,null,12_000_000L,0.05))
        assertNull(CaptureQuality.hint(false,2,false,null,null,1_000_000L,0.1))
        assertNull(CaptureQuality.hint(false,2,false,null,null,12_000_000L,Double.NaN))
        assertEquals("Low light · hold steady",CaptureQuality.hint(false,2,false,null,null,50_000_000L,null))
    }
    @Test fun faceMetadataDoesNotAssertPortrait(){
        assertEquals("Natural",CaptureQuality.faceLook().profile)
    }
    @Test fun qualityWarningResetsReadiness(){
        val r=CaptureReadiness()
        assertEquals("Settling",r.evaluate(0,2,2,2,false,true,true,false))
        assertEquals("Ready to capture",r.evaluate(450,2,2,2,false,true,true,false))
        assertEquals("Hold steady",r.evaluate(500,2,2,2,false,true,true,false,"Hold steady"))
        assertEquals("Settling",r.evaluate(600,2,2,2,false,true,true,false))
        assertEquals("Ready to capture",r.evaluate(1050,2,2,2,false,true,true,false))
    }
}
