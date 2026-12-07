package io.cameraprobe.scanner

import android.animation.ValueAnimator
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View

/**
 * HWUI AGSL effect on the camera-only parent RenderNode.
 * Camera SurfaceTexture stays owned by the existing TextureView.
 * No camera readback or extra camera output stream.
 */
@TargetApi(33)
class GpuViewfinder(private val view:View){
    private var current:PreviewGrade.Key?=null
    private var animation:ValueAnimator?=null
    private var failed=false
    private var shader:RuntimeShader?=null
    val active get()=current!=null&&!failed
    fun clear(){
        animation?.cancel();animation=null
        view.setRenderEffect(null);current=null;shader=null
    }
    fun update(key:PreviewGrade.Key):Boolean{
        if(failed)return false
        if(!view.isHardwareAccelerated||!view.isAttachedToWindow)return false
        if(key==current)return true
        return try{
            val previous=current
            animation?.cancel();animation=null
            val prior=previous?:key
            val a=PreviewGrade.cube(prior);val b=PreviewGrade.cube(key)
            val atlas=Bitmap.createBitmap(a+b,289,34,Bitmap.Config.ARGB_8888)
            val t=PreviewGrade.tone(prior)+PreviewGrade.tone(key)
            val tone=Bitmap.createBitmap(IntArray(t.size){i->val v=t[i];0xff000000.toInt() or (v shl 16) or (v shl 8) or v},256,2,Bitmap.Config.ARGB_8888)
            val s=RuntimeShader(SOURCE)
            fun data(bitmap:Bitmap)=BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply{setFilterMode(BitmapShader.FILTER_MODE_NEAREST)}
            s.setInputBuffer("cube",data(atlas));s.setInputBuffer("toneMap",data(tone))
            shader=s
            fun draw(f:Float){
                s.setFloatUniform("transition",f)
                view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s,"camera"))
            }
            draw(if(previous==null)1f else 0f)
            current=key
            if(previous!=null){
                animation=ValueAnimator.ofFloat(0f,1f).apply{
                    duration=280L
                    addUpdateListener{a->
                        if(shader===s&&!failed){
                            try{draw(a.animatedValue as Float)}
                            catch(e:RuntimeException){failed=true;clear()}
                        }
                    }
                    start()
                }
            }
            true
        }catch(e:RuntimeException){failed=true;clear();false}
    }
    companion object{
        const val SOURCE="""
            uniform shader camera;
            uniform shader cube;
            uniform shader toneMap;
            uniform float transition;
            float3 node(float3 p, float row) {
                return float3(cube.eval(float2(p.g*17.0+p.b+0.5,p.r+row*17.0+0.5)).rgb);
            }
            float3 grade(float3 rgb,float row) {
                float3 q=floor(clamp(rgb,0.0,1.0)*255.0+0.5);
                float y=floor((dot(q,float3(54.0,183.0,19.0))+128.0)/256.0);
                float target=float(toneMap.eval(float2(y+0.5,row+0.5)).r)*255.0;
                float d=clamp(floor(target+0.5)-y,-min(q.r,min(q.g,q.b)),255.0-max(q.r,max(q.g,q.b)));
                float3 v=(q+d)*16.0/255.0;
                float3 base=min(floor(v),float3(15.0));
                float3 w=floor((v-base)*256.0+0.5)/256.0;
                float3 first;float3 second;float hi;float mid;float lo;
                if(w.r>=w.g){
                    if(w.g>=w.b){first=float3(1,0,0);second=float3(0,1,0);hi=w.r;mid=w.g;lo=w.b;}
                    else if(w.r>=w.b){first=float3(1,0,0);second=float3(0,0,1);hi=w.r;mid=w.b;lo=w.g;}
                    else{first=float3(0,0,1);second=float3(1,0,0);hi=w.b;mid=w.r;lo=w.g;}
                }else{
                    if(w.r>=w.b){first=float3(0,1,0);second=float3(1,0,0);hi=w.g;mid=w.r;lo=w.b;}
                    else if(w.g>=w.b){first=float3(0,1,0);second=float3(0,0,1);hi=w.g;mid=w.b;lo=w.r;}
                    else{first=float3(0,0,1);second=float3(0,1,0);hi=w.b;mid=w.g;lo=w.r;}
                }
                return node(base,row)*(1.0-hi)+node(base+first,row)*(hi-mid)+node(base+first+second,row)*(mid-lo)+node(base+float3(1.0),row)*lo;
            }
            half4 main(float2 p){
                half4 c=camera.eval(p);
                if(c.a<=0.0)return c;
                float3 rgb=float3(c.rgb/c.a);
                float3 result=grade(rgb,1.0);
                if(transition<1.0)result=mix(grade(rgb,0.0),result,transition);
                return half4(half3(result)*c.a,c.a);
            }
        """
    }
}
