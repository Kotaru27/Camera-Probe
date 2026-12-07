package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test

class RegionalMeterTest {
    private fun scene(c:Double,s:Double)=DoubleArray(768){i->if(i%32 in 8..23&&i/32 in 6..17)c else s}
    private val l=ProExposure.Limits(72,3200,100_000L,1_000_000_000L,1_000_000_000L,33_333_333L)
    private fun plan(s:ProExposure.Scene,iso:Int=72,time:Long=2_240_533L,ev:Int=0)=AutoProCapture.choose(l,true,false,AutoProCapture.Evidence(iso,time,s,true,true,ev,100))
    @Test fun uniformIsAmbiguous(){
        for(v in listOf(.10,.50,.98)){
            val s=RegionalMeter.analyze(DoubleArray(768){v})!!
            assertEquals(0.0,RegionalMeter.advice(s).ev,0.0)
            assertEquals(v,s.center,1e-9);assertEquals(0.0,s.centerEdges,0.0)
        }
    }
    @Test fun invalidSamplesRejected(){
        assertNull(RegionalMeter.analyze(DoubleArray(20)))
        assertNull(RegionalMeter.analyze(DoubleArray(768){Double.NaN}))
        assertNull(RegionalMeter.analyze(DoubleArray(768){1.01}))
    }
    @Test fun backlightWithHeadroom(){
        val s=RegionalMeter.analyze(scene(.24,.73))!!
        assertEquals(.20,RegionalMeter.advice(s).ev,0.0)
        assertEquals(.24,s.center,1e-9);assertEquals(.73,s.surround,1e-9)
    }
    @Test fun competingHighlightsTakePriority(){
        val s=RegionalMeter.analyze(scene(.24,.96))!!
        assertEquals(-.20,RegionalMeter.advice(s).ev,0.0)
        val v=RegionalMeter.analyze(scene(.46,.96))!!
        assertEquals(-.33,RegionalMeter.advice(v).ev,0.0)
    }
    @Test fun requiresTemporalAgreement(){
        val a=RegionalMeter.analyze(scene(.24,.73))!!
        val b=RegionalMeter.analyze(scene(.46,.96))!!
        assertNull(RegionalMeter.confirmed(a,null,true))
        assertNull(RegionalMeter.confirmed(a,a,false))
        assertNull(RegionalMeter.confirmed(a,b,true))
        assertEquals(.20,RegionalMeter.confirmed(a,a,true)!!.ev,0.0)
        assertNull(RegionalMeter.confirmed(a,RegionalMeter.analyze(scene(.16,.73)),true))
    }
    @Test fun syntheticDaylightBaselinesDoNotForceChange(){
        val a=plan(ProExposure.Scene(.013,.056,.0904,true,.530))
        val b=plan(ProExposure.Scene(0.0,.088,.0257,true,.642),time=594_254L)
        for(p in listOf(a,b)){
            assertNotNull(p.decision);assertEquals(false,p.changed)
            assertEquals("Baseline retained · no exposure change",p.reason)
            assertEquals(0.0,p.correctionEv,0.0)
        }
    }
    @Test fun regionalExposureChangesOnlyWithEvidence(){
        val stats=RegionalMeter.analyze(scene(.46,.96))!!
        val s=ProExposure.Scene(.01,.10,.01,true,.80,stats,RegionalMeter.confirmed(stats,stats,true))
        val p=plan(s);assertNotNull(p.decision);assertEquals(true,p.changed)
        assertEquals(-.33,p.correctionEv,0.0);assertTrue(p.decision!!.timeNs<2_240_533L)
        val n=plan(s.copy(regionalAdvice=null));assertEquals(false,n.changed)
        assertEquals(0.0,plan(s,ev=-1).correctionEv,0.0)
    }
    @Test fun centralLiftBoundedAndDisabledInDimScenes(){
        val stats=RegionalMeter.analyze(scene(.24,.73))!!
        val s=ProExposure.Scene(.0,.10,.01,true,.60,stats,RegionalMeter.confirmed(stats,stats,true))
        val p=plan(s);assertNotNull(p.decision);assertEquals(.20,p.correctionEv,0.0)
        assertEquals(0.0,plan(s.copy(mean=.22)).correctionEv,0.0)
    }
}
