package io.cameraprobe.scanner
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PhotoRenderTest {
    private val neutral=CinemaColor.Stats(0.50,0.1,0.01,0.1,0.1)
    private val dark=CinemaColor.Stats(0.23,0.35,0.0,0.1,0.1)
    private val identity=CinemaColor.Lut("Off",0,false)
    private fun gray(x:Int)=0xff000000.toInt() or (x shl 16) or (x shl 8) or x
    private fun run(pixels:IntArray,w:Int,h:Int,p:PhotoRender.Plan):IntArray{
        val dst=pixels.copyOf()
        PhotoRender.render(w,h,p,{y,row->dst.copyInto(row,0,y*w,(y+1)*w)},{y,row->row.copyInto(dst,y*w)},identity)
        return dst
    }
    @Test fun toneMonotonicAndEndpoints(){
        for(s in listOf(neutral,dark,neutral.copy(highlights=0.2)))for(strength in 0..100 step 10){
            val t=PhotoRender.tone(PhotoRender.plan(s,100,strength,"Film"))
            assertEquals(0,t[0]);assertEquals(255,t[255])
            for(i in 1..255)assertTrue(t[i]>=t[i-1])
        }
    }
    @Test fun shadowAndHighlightAdapt(){
        val n=PhotoRender.plan(neutral,100,100,"Film")
        val d=PhotoRender.plan(dark,1600,100,"Natural")
        assertTrue(d.shadowLift>n.shadowLift);assertTrue(d.noise>n.noise);assertEquals(0,d.detail)
        val h=PhotoRender.plan(neutral.copy(highlights=0.2),100,100,"Film")
        assertTrue(h.shoulder>n.shoulder)
        assertTrue(PhotoRender.tone(d)[32]>32);assertTrue(PhotoRender.tone(h)[224]<224)
    }
    @Test fun thermalDisablesSpatial(){
        val p=PhotoRender.plan(dark,1600,100,"Natural",false)
        assertFalse(p.spatial);assertEquals(0,p.noise);assertEquals(0,p.localContrast);assertEquals(0,p.detail)
        assertTrue(p.shadowLift>0)
    }
    @Test fun strengthZeroIsIdentity(){
        val p=PhotoRender.plan(dark,1600,0,"Natural")
        val src=IntArray(171){0xff000000.toInt() or ((it*87121) and 0xffffff)}
        assertArrayEquals(src,run(src,19,9,p))
    }
    @Test fun flatNoiseReducedWithoutCrossingStrongEdge(){
        val w=32;val h=32;val p=PhotoRender.Plan(0,0,0,0,65,true)
        val src=IntArray(w*h){i->gray((if(i%w<16)60 else 180)+if((i/w+i%w)%2==0)4 else -4)}
        val out=run(src,w,h,p);val i=10*w+8
        assertTrue(abs(PhotoRender.luma(out[i])-60)<abs(PhotoRender.luma(src[i])-60))
        assertEquals(src[10*w+15],out[10*w+15]);assertEquals(src[10*w+16],out[10*w+16])
    }
    @Test fun neutralFlatFieldsAndSmallImages(){
        val p=PhotoRender.Plan(8,6,15,10,30,true)
        for(w in listOf(1,2,17))for(h in listOf(1,2,23)){
            val src=IntArray(w*h){gray(100)}
            assertTrue(run(src,w,h,p).all{it==gray(PhotoRender.tone(p)[100])})
        }
    }
    @Test fun hueDifferencesAndGamutProtected(){
        val p=0xff6496c8.toInt();val q=PhotoRender.shift(p,100)
        assertEquals(50,((q ushr 8) and 255)-((q ushr 16) and 255));assertEquals(50,(q and 255)-((q ushr 8) and 255))
        assertEquals(255,q and 255);assertEquals(0xff0000ff.toInt(),PhotoRender.shift(0xff0000ff.toInt(),80))
    }
    @Test fun ringReadsEachRowBeforeOverwrite(){
        val w=43;val h=61;val src=IntArray(w*h){gray((it*17)%256)}
        val p=PhotoRender.Plan(4,3,15,10,0,true);val immutable=IntArray(src.size);val seen=IntArray(h)
        PhotoRender.render(w,h,p,{y,row->seen[y]++;src.copyInto(row,0,y*w,(y+1)*w)},{y,row->row.copyInto(immutable,y*w)},identity)
        assertTrue(seen.all{it==1});assertArrayEquals(immutable,run(src,w,h,p))
    }
}
