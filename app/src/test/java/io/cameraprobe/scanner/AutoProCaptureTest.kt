package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test
class AutoProCaptureTest {
    private val l=ProExposure.Limits(50,3200,100_000L,1_000_000_000L,1_000_000_000L,33_333_333L)
    private val s=ProExposure.Scene(0.01,0.12,0.01,true,0.52)
    private val e=AutoProCapture.Evidence(200,8_000_000L,s,true,true,0,100)
    private fun plan(e:AutoProCapture.Evidence=this.e,supported:Boolean=true,disabled:Boolean=false)=AutoProCapture.choose(l,supported,disabled,e)
    @Test fun daylightBounded(){val d=plan().decision!!;assertTrue(d.iso<=200);assertTrue(d.timeNs<=e.time!!);assertTrue(d.frameNs>=d.timeNs)}
    @Test fun evidenceAndCapabilitiesGate(){
        assertNull(plan(supported=false).decision);assertNull(plan(disabled=true).decision)
        assertNull(plan(e.copy(stable=false)).decision);assertNull(plan(e.copy(aligned=false)).decision)
        assertNull(plan(e.copy(scene=null)).decision);assertNull(plan(e.copy(scene=s.copy(motion=Double.NaN))).decision)
    }
    @Test fun motionCapsShutter(){val d=plan(e.copy(time=12_000_000L,scene=s.copy(motion=0.15))).decision!!;assertTrue(d.timeNs<=8_333_333L)}
    @Test fun lowLightKeepsNativeShutter(){val d=plan(e.copy(time=40_000_000L,iso=800,scene=s.copy(mean=0.22))).decision!!;assertEquals(40_000_000L,d.timeNs)}
    @Test fun excessiveNoiseFallsBack(){assertNull(plan(e.copy(time=100_000_000L,iso=1600,scene=s.copy(motion=0.2))).decision)}
    @Test fun compensationNotDoubleCounted(){
        val h=s.copy(highlights=0.08);val a=plan(e.copy(scene=h,evIndex=0)).decision!!;val b=plan(e.copy(scene=h,evIndex=-1)).decision!!
        assertTrue(a.iso.toDouble()*a.timeNs<b.iso.toDouble()*b.timeNs)
    }
    @Test fun verificationNeedsActualMetadata(){
        val p=plan();val d=p.decision!!
        assertEquals(true,AutoProCapture.matched(p,true,d.iso,d.timeNs,d.frameNs,100))
        assertEquals(false,AutoProCapture.matched(p,false,d.iso,d.timeNs,d.frameNs,100))
        assertEquals(false,AutoProCapture.matched(p,true,d.iso*2,d.timeNs,d.frameNs,100))
        assertEquals(false,AutoProCapture.matched(p,true,d.iso,d.timeNs,d.frameNs,200))
        assertNull(AutoProCapture.matched(p,true,d.iso,null,d.frameNs,100))
    }
}
