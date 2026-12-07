package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test
class CompositionMotionTest {
    @Test fun noAdviceForFlatOrInvalid(){
        assertNull(CompositionAdvice.suggest(400,300,DoubleArray(64){.5}))
        assertNull(CompositionAdvice.suggest(400,300,DoubleArray(63)))
        assertNull(CompositionAdvice.suggest(400,300,DoubleArray(64){Double.NaN}))
    }
    @Test fun mildCropOnlyWhenMarginsQuiet(){
        val grid=DoubleArray(64){i->if(i/8 in 2..5&&i%8 in 2..5&&i%2==0).9 else .3}
        val s=CompositionAdvice.suggest(400,300,grid)!!
        assertEquals("3:2",s.ratio);assertTrue(s.retained>=.82)
        val edge=DoubleArray(64){i->if(i/8==0||i/8==7)if(i%2==0).9 else .1 else .5}
        assertNull(CompositionAdvice.suggest(400,300,edge))
        assertNull(CompositionAdvice.suggest(100,100,grid))
    }
    @Test fun levelAndMotionGuards(){
        assertEquals(0.0,MotionLevelPolicy.roll(0.0,9.8,0.0)!!,1e-8)
        assertEquals(0.0,MotionLevelPolicy.roll(9.8,0.0,0.0)!!,1e-8)
        assertNull(MotionLevelPolicy.roll(0.0,0.0,9.8))
        assertNull(MotionLevelPolicy.roll(0.0,0.0,0.0))
        assertNull(MotionLevelPolicy.angularSpeed(Double.NaN,0.0,0.0))
        assertEquals(.5,MotionLevelPolicy.angularSpeed(.3,.4,0.0)!!,1e-8)
        assertEquals("Hold steady · phone motion",MotionLevelPolicy.hint(.5,8.0))
        assertNull(MotionLevelPolicy.hint(.05,1.0))
    }
}
