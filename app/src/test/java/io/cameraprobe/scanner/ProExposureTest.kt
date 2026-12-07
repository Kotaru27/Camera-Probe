package io.cameraprobe.scanner
import org.junit.Test
import org.junit.Assert.*

class ProExposureTest {
    private val limits=ProExposure.Limits(72,16280,100000,21000000000L,32000000000L,33333333)
    private val calm=ProExposure.Scene(0.0,0.1,0.0,true)
    @Test fun manualClamps(){val x=ProExposure.manual(limits,1,Long.MAX_VALUE)!!;assertEquals(72,x.iso);assertEquals(21000000000L,x.timeNs);assertTrue(x.frameNs>=x.timeNs)}
    @Test fun motionCaps(){val x=ProExposure.choose(limits,1000,30000000,calm.copy(motion=0.2),0.0)!!;assertTrue(x.timeNs<=8333333L);assertTrue(x.iso>=72)}
    @Test fun highlightProtection(){val a=ProExposure.choose(limits,400,10000000,calm,0.0)!!;val b=ProExposure.choose(limits,400,10000000,calm.copy(highlights=0.1),0.0)!!;assertTrue(b.iso.toDouble()*b.timeNs<a.iso.toDouble()*a.timeNs)}
    @Test fun positiveEv(){val a=ProExposure.choose(limits,400,10000000,calm,0.0)!!;val b=ProExposure.choose(limits,400,10000000,calm,1.0)!!;assertTrue(b.iso.toDouble()*b.timeNs>a.iso.toDouble()*a.timeNs)}
    @Test fun invalidFallsBack(){assertNull(ProExposure.choose(limits,100,1000000,calm.copy(valid=false),0.0));assertNull(ProExposure.manual(limits.copy(frameMax=1),100,1000000))}
    @Test fun frameBound(){val l=limits.copy(timeMax=5000000,frameMax=6000000,frameMin=3000000);val x=ProExposure.choose(l,400,1000000,calm,0.0)!!;assertTrue(x.timeNs<=5000000);assertTrue(x.frameNs<=6000000);assertTrue(x.iso<=16280)}
    @Test fun dimStaticAllowsLongerShutter(){val s=calm.copy(mean=0.2,shadows=0.25);val x=ProExposure.choose(limits,2000,60000000,s,0.0)!!;assertTrue(x.timeNs>33333333L);assertTrue(x.timeNs<=66666667L)}
    @Test fun impossibleExposureFallsBack(){assertNull(ProExposure.choose(limits,16280,100000000,calm.copy(motion=0.2),0.0))}
    @Test fun dimMotionStillCapped(){val x=ProExposure.choose(limits,400,10000000,calm.copy(mean=0.2,motion=0.2),0.0)!!;assertTrue(x.timeNs<=8333333L)}
}
