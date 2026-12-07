package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test
class SignatureRenderingTest {
    @Test fun monotoneNeutralRamps(){
        for(p in SignatureColor.profiles)for(dim in listOf(false,true))for(strength in listOf(0,45,85,100)){
            val lut=CinemaColor.Lut(p,strength,dim);var prev=-1
            for(i in 0..255){val v=lut.apply(i*0x010101) and 0xffffff;assertEquals(0,v%0x010101);assertTrue(v>=prev);prev=v}
            assertEquals(0,lut.apply(0) and 0xffffff);assertEquals(0xffffff,lut.apply(0xffffff) and 0xffffff)
        }
    }
    @Test fun darkScenesUseGentlerCurve(){
        val p=0xff404040.toInt()
        val dim=CinemaColor.Lut("Cinematic",85,true).apply(p) and 255
        val bright=CinemaColor.Lut("Cinematic",85,false).apply(p) and 255
        assertTrue(kotlin.math.abs(dim-64)<kotlin.math.abs(bright-64))
    }
    @Test fun sharedAutomaticStrength(){
        assertEquals(85,AutoPreviewPolicy.chooseLook(CinemaColor.Stats(.5,.1,.01,.1,.1)).strength)
        assertEquals(45,AutoPreviewPolicy.chooseLook(CinemaColor.Stats(.2,.4,.0,.0,.0)).strength)
    }
    private fun field(uniform:Boolean,iso:Int?=100,strength:Int=85):SignatureLighting.Field?{
        val a=SignatureLighting.Accumulator(32,32)
        for(y in 0..31)for(x in 0..31)a.add(x,y,if(uniform).5 else if(x<16).2 else .8)
        return a.finish(.5,strength,iso)
    }
    @Test fun localLightingBoundedAndSmooth(){
        val f=field(false)!!;val a=DoubleArray(32);f.row(16,a)
        assertTrue(a.first()>0);assertTrue(a.last()<0)
        assertTrue(a.all{kotlin.math.abs(it)<=6})
        assertTrue((1..31).all{kotlin.math.abs(a[it]-a[it-1])<=3})
        assertEquals(0,SignatureLighting.delta(0,6.0));assertEquals(0,SignatureLighting.delta(255,-6.0))
    }
    @Test fun localLightingGuards(){
        assertNull(field(true));assertNull(field(false,null));assertNull(field(false,800));assertNull(field(false,100,0))
        val a=SignatureLighting.Accumulator(32,32);a.add(0,0,.2);assertNull(a.finish(.5,85,100))
    }
    @Test fun previewGlobalTransformSharesToneAndLattice(){
        val s=CinemaColor.Stats(.5,.1,.01,.1,.1);val p=AutoPreviewPolicy.chooseLook(s)
        val k=PreviewGrade.key(p.profile,p.strength,p.dim,s,100)
        assertArrayEquals(CinemaColor.Lut(p.profile,p.strength,p.dim).atlas(),PreviewGrade.cube(k))
        assertArrayEquals(PhotoRender.tone(PhotoRender.plan(s,100,p.strength,p.profile,false)),PreviewGrade.tone(k))
    }
}
