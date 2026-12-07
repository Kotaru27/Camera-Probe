package io.cameraprobe.scanner

import kotlin.math.*

/** Advisory framing only, on the saved image's pixel axes. No pixels are cropped. */
object CompositionAdvice {
    data class Suggestion(val ratio:String,val retained:Double)
    fun suggest(w:Int,h:Int,grid:DoubleArray):Suggestion?{
        if(w<=0||h<=0||grid.size!=64||grid.any{!it.isFinite()||it !in 0.0..1.0})return null
        // Contrast evidence is not subject detection. Only suggest a mild centered crop
        // when both outer margins are low contrast and the center has useful structure.
        val energy=DoubleArray(64)
        for(y in 0..7)for(x in 0..7){
            val i=y*8+x;var sum=0.0;var n=0
            if(x>0){sum+=abs(grid[i]-grid[i-1]);n++}
            if(x<7){sum+=abs(grid[i]-grid[i+1]);n++}
            if(y>0){sum+=abs(grid[i]-grid[i-8]);n++}
            if(y<7){sum+=abs(grid[i]-grid[i+8]);n++}
            energy[i]=sum/n
        }
        val total=energy.sum()
        if(total<2.0)return null
        val ratio=max(w,h).toDouble()/min(w,h)
        // 4:3 -> 3:2, or 3:2 -> 16:9. No aggressive crop.
        val target=when {ratio in 1.30..1.38->1.5;ratio in 1.45..1.55->16.0/9;else->return null}
        val retained=ratio/target
        if(retained<.82||retained>=1)return null
        val vertical=w>=h
        val edge=(0..63).filter{if(vertical)it/8==0||it/8==7 else it%8==0||it%8==7}.sumOf{energy[it]}
        if(edge/total>.12)return null
        return Suggestion(if(target==1.5)"3:2" else "16:9",retained)
    }
}

/** IMU guidance: no new camera requests and no claim of optical blur measurement. */
object MotionLevelPolicy {
    fun angularSpeed(x:Double,y:Double,z:Double):Double?{
        if(listOf(x,y,z).any{!it.isFinite()})return null
        return sqrt(x*x+y*y+z*z).takeIf{it.isFinite()}
    }
    fun roll(x:Double,y:Double,z:Double):Double?{
        if(listOf(x,y,z).any{!it.isFinite()})return null
        val norm=sqrt(x*x+y*y+z*z)
        if(norm !in 7.0..12.0||hypot(x,y)<norm*.65)return null
        val angle=atan2(x,y)*180/PI
        return angle-round(angle/90)*90
    }
    fun hint(speed:Double?,roll:Double?):String?{
        if(speed!=null&&speed.isFinite()&&speed>.22)return "Hold steady · phone motion"
        if(roll!=null&&roll.isFinite()&&abs(roll)>3)return "Level guide · "+abs(roll).roundToInt()+"°"
        return null
    }
}
