package io.cameraprobe.scanner
import org.junit.Test
import org.junit.Assert.*

class SubjectPolicyTest {
    private val box=SubjectPolicy.Box(10.0,20.0,4010.0,3020.0)
    @Test fun readyRequiresDwell(){
        val r=CaptureReadiness()
        assertEquals("Settling",r.evaluate(1000,2,2,2,false,true,true,false))
        assertEquals("Settling",r.evaluate(1400,2,2,2,false,true,true,false))
        assertEquals("Ready to capture",r.evaluate(1450,2,2,2,false,true,true,false))
        assertEquals("Focusing",r.evaluate(1500,2,1,2,false,true,true,false))
        assertEquals("Settling",r.evaluate(1600,2,2,2,false,true,true,false))
    }
    @Test fun readinessHandlesUnsupportedAndUnknown(){
        val r=CaptureReadiness()
        assertEquals("Metering light",r.evaluate(0,null,2,2,false,true,true,false))
        assertEquals("Low light · capture available",r.evaluate(1,4,2,2,false,true,true,false))
        assertEquals("Selecting look",r.evaluate(2,2,null,2,true,false,true,false))
        assertEquals("Settling",r.evaluate(3,2,null,2,true,false,false,false))
        assertEquals("Ready · native camera",r.evaluate(500,2,null,2,true,false,false,false))
        assertEquals("Adjusting subject",r.evaluate(501,2,2,2,false,true,true,true))
    }
    @Test fun coordinatesRoundTrip(){
        for(rotation in listOf(0,90,180,270))for(mirror in listOf(false,true)){
            val p=SubjectPolicy.toSensor(0.17,0.81,rotation,mirror,box)
            val q=SubjectPolicy.toView(p,rotation,mirror,box)
            assertEquals(0.17,q.x,1e-8);assertEquals(0.81,q.y,1e-8)
        }
    }
    @Test fun cropAndTapClamp(){
        val c=SubjectPolicy.crop(box,16.0/9)
        assertEquals(16.0/9,c.width/c.height,1e-8)
        assertTrue(c.t>box.t&&c.b<box.b)
        for(p in listOf(SubjectPolicy.Point(c.l,c.t),SubjectPolicy.Point(c.r,c.b))){
            val b=SubjectPolicy.tapRegion(p,c);assertTrue(b.valid())
            assertTrue(b.l>=c.l&&b.r<=c.r&&b.t>=c.t&&b.b<=c.b)
        }
    }
    @Test fun faceUnionIgnoresInvalidAndClips(){
        val a=SubjectPolicy.Box(0.0,10.0,400.0,600.0);val b=SubjectPolicy.Box(2000.0,800.0,3000.0,1600.0)
        val u=SubjectPolicy.union(listOf(a,b,SubjectPolicy.Box(1.0,1.0,0.0,0.0)),box)!!
        assertEquals(box.l,u.l,0.0);assertEquals(3000.0,u.r,0.0)
        assertNull(SubjectPolicy.union(emptyList(),box))
        assertEquals("Allow space around your subject",SubjectPolicy.framing(u,box))
    }
    @Test fun tapConfirmationRequiresRegionOverlap(){
        val a=SubjectPolicy.Box(0.0,0.0,100.0,100.0)
        assertEquals(1.0,SubjectPolicy.overlap(a,a),0.0)
        assertEquals(0.0,SubjectPolicy.overlap(a,a.copy(l=200.0,r=300.0)),0.0)
        assertTrue(SubjectPolicy.overlap(a,a.copy(l=10.0,r=110.0))>0.5)
    }
    @Test fun readinessResetsAfterMissingSamples(){
        val r=CaptureReadiness()
        assertEquals("Settling",r.evaluate(0,2,2,2,false,true,true,false))
        assertEquals("Settling",r.evaluate(1000,2,2,2,false,true,true,false))
        assertEquals("Ready to capture",r.evaluate(1450,2,2,2,false,true,true,false))
    }
    @Test fun regionsIgnoreSmallJitter(){
        val a=SubjectPolicy.Box(1000.0,1000.0,1500.0,1500.0)
        assertFalse(SubjectPolicy.different(a,a.copy(l=1020.0,r=1520.0),box))
        assertTrue(SubjectPolicy.different(a,a.copy(l=2000.0,r=2500.0),box))
        assertTrue(SubjectPolicy.different(a,null,box))
    }
}
