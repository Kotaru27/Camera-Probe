package io.cameraprobe.scanner
import org.junit.Test
import org.junit.Assert.*

class AutoPreviewPolicyTest {
    private val neutral=CinemaColor.Stats(0.5,0.10,0.01,0.10,0.05)
    private val dim=CinemaColor.Stats(0.23,0.35,0.0,0.02,0.01)
    private fun observe(p:AutoPreviewPolicy,t:Long,s:CinemaColor.Stats=neutral,ev:Double=0.0,sig:DoubleArray=DoubleArray(12),converged:Boolean=true)=
        p.observe(AutoPreviewPolicy.Observation(t,s,sig,ev,converged),1.0/3.0,-6,6)
    @Test fun stationarySixtySeconds(){
        val p=AutoPreviewPolicy();var decisions=0
        for(t in 0L..60_000L step 200L){
            val d=observe(p,t,neutral.copy(mean=if(t%400L==0L)0.47 else 0.53))
            if(d!=null)decisions++
        }
        assertEquals(1,decisions);assertEquals(0,p.decision!!.compensation)
    }
    @Test fun brightnessThresholdJitterDoesNotSwitchProfile(){
        val p=AutoPreviewPolicy();var decisions=0
        for(t in 0L..40_000L step 200L){
            val d=observe(p,t,neutral.copy(mean=if(t%400L==0L)0.29 else 0.34))
            if(d!=null)decisions++
        }
        assertEquals(1,decisions)
    }
    @Test fun trueLightingChangeAdaptsOnce(){
        val p=AutoPreviewPolicy();for(t in 0L..5000L step 200L)observe(p,t)
        var count=0
        for(t in 5200L..14000L step 200L){
            val d=observe(p,t,dim,6.0)
            if(d!=null){count++;p.compensationChanged(t)}
        }
        assertEquals(1,count);assertEquals("Natural",p.decision!!.look.profile);assertEquals(1,p.decision!!.compensation)
    }
    @Test fun compensationTransientCannotReclassify(){
        val p=AutoPreviewPolicy();for(t in 0L..1000L step 200L)observe(p,t,dim,6.0)
        assertEquals(1,p.decision!!.compensation)
        p.compensationChanged(1000)
        for(t in 1200L..12000L step 200L)assertNull(observe(p,t,neutral.copy(mean=0.37),6.33))
        assertEquals("Natural",p.decision!!.look.profile)
    }
    @Test fun sceneStructureChangeAllowedAfterDwell(){
        val p=AutoPreviewPolicy();for(t in 0L..5000L step 200L)observe(p,t)
        val landscape=neutral.copy(foliage=0.5)
        var count=0
        for(t in 5200L..16000L step 200L)if(observe(p,t,landscape,0.0,DoubleArray(12){if(it%2==0)1.0 else -1.0})!=null)count++
        assertEquals(1,count);assertEquals("Landscape",p.decision!!.look.profile)
    }
    @Test fun transientMotionDoesNotSwitch(){
        val p=AutoPreviewPolicy();for(t in 0L..5000L step 200L)observe(p,t)
        assertNull(observe(p,5200,dim,6.0,DoubleArray(12){1.0}))
        for(t in 5400L..12000L step 200L)assertNull(observe(p,t))
        assertEquals("Cinematic",p.decision!!.look.profile)
    }
    @Test fun invalidAndUnconvergedDoNotDecide(){
        val p=AutoPreviewPolicy()
        for(t in 0L..10000L step 200L)assertNull(observe(p,t,converged=false))
        assertNull(observe(p,10200,ev=Double.NaN));assertNull(p.decision)
        assertNull(AutoPreviewPolicy.exposureEv(null,1000L));assertNull(AutoPreviewPolicy.exposureEv(100,0L))
    }
    @Test fun boundedCompensation(){
        assertEquals(1,AutoPreviewPolicy.compensation(dim,6.0,1.0/3.0,-6,6))
        assertEquals(0,AutoPreviewPolicy.compensation(dim,6.0,0.0,-6,6))
        assertEquals(0,AutoPreviewPolicy.compensation(dim,6.0,1.0,-6,6))
        assertEquals(0,AutoPreviewPolicy.compensation(dim,6.0,1.0/3.0,-6,0))
        assertEquals(-1,AutoPreviewPolicy.compensation(neutral.copy(mean=0.7,highlights=0.2),0.0,1.0/3.0,-6,6))
    }
    @Test fun signatureIgnoresUniformBrightnessShift(){
        val a=DoubleArray(768){if(it%32<16)0.25 else 0.55}
        val x=AutoPreviewPolicy.signature(a);val y=AutoPreviewPolicy.signature(DoubleArray(768){a[it]+0.1})
        for(i in x.indices)assertEquals(x[i],y[i],1e-8)
    }
}
