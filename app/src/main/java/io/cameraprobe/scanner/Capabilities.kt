package io.cameraprobe.scanner

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject

object Capabilities {
    fun formatName(f: Int) = when (f) {
        ImageFormat.JPEG -> "JPEG"; ImageFormat.RAW_SENSOR -> "RAW_SENSOR"; ImageFormat.YUV_420_888 -> "YUV_420_888"
        ImageFormat.PRIVATE -> "PRIVATE"; ImageFormat.RAW10 -> "RAW10"; ImageFormat.RAW12 -> "RAW12"
        ImageFormat.DEPTH16 -> "DEPTH16"; ImageFormat.HEIC -> "HEIC"; else -> "format_$f"
    }
    private fun facing(i: Int?) = when(i) { C.LENS_FACING_BACK -> "BACK"; C.LENS_FACING_FRONT -> "FRONT"; C.LENS_FACING_EXTERNAL -> "EXTERNAL"; else -> "UNKNOWN" }
    private fun level(i: Int?) = when(i) { C.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"; C.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"; C.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"; C.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"; C.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"; else -> "UNKNOWN" }
    fun has(c: C, value: Int) = c.get(C.REQUEST_AVAILABLE_CAPABILITIES)?.contains(value) == true
    fun array(values: IntArray?) = if(values == null) JSONObject.NULL else JSONArray(values.toList())
    fun size(s: Size?) = if(s == null) JSONObject.NULL else JSONObject().put("width",s.width).put("height",s.height)
    private fun ranges(r: android.util.Range<*>?) = if(r == null) JSONObject.NULL else JSONObject().put("min",r.lower).put("max",r.upper)
    private fun streams(c: C, key: C.Key<android.hardware.camera2.params.StreamConfigurationMap>): JSONObject {
        val map = c.get(key) ?: return JSONObject().put("state", "NOT_ADVERTISED")
        val out = JSONObject()
        for(f in map.outputFormats) {
            val sizes = JSONArray()
            for(s in map.getOutputSizes(f).orEmpty()) {
                val o = JSONObject().put("width",s.width).put("height",s.height)
                runCatching { o.put("min_frame_ns",map.getOutputMinFrameDuration(f,s)).put("stall_ns",map.getOutputStallDuration(f,s)) }
                sizes.put(o)
            }
            out.put(formatName(f),sizes)
            if(key == C.SCALER_STREAM_CONFIGURATION_MAP) runCatching {
                val high = map.getHighResolutionOutputSizes(f).orEmpty()
                if(high.isNotEmpty()) out.put(formatName(f)+"_high_resolution",JSONArray(high.map { size(it) }))
            }
        }
        out.put("preview",JSONArray(map.getOutputSizes(SurfaceTexture::class.java).orEmpty().map { size(it) }))
        return out
    }
    fun scan(manager: CameraManager, id: String): JSONObject {
        val c = manager.getCameraCharacteristics(id)
        val cap = c.get(C.REQUEST_AVAILABLE_CAPABILITIES)
        val o = JSONObject().put("camera_id",id).put("facing",facing(c.get(C.LENS_FACING)))
            .put("hardware_level",level(c.get(C.INFO_SUPPORTED_HARDWARE_LEVEL)))
            .put("capabilities_codes",array(cap))
            .put("manual_sensor_advertised",has(c,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR))
            .put("manual_post_processing_advertised",has(c,C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING))
            .put("raw_advertised",has(c,C.REQUEST_AVAILABLE_CAPABILITIES_RAW))
            .put("burst_advertised",has(c,C.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE))
            .put("logical_multi_camera",has(c,C.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA))
            .put("physical_ids",JSONArray(c.physicalCameraIds.sorted()))
            .put("sensor_orientation",c.get(C.SENSOR_ORIENTATION) ?: JSONObject.NULL)
            .put("iso_range",ranges(c.get(C.SENSOR_INFO_SENSITIVITY_RANGE)))
            .put("exposure_ns_range",ranges(c.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE)))
            .put("max_frame_duration_ns",c.get(C.SENSOR_INFO_MAX_FRAME_DURATION) ?: JSONObject.NULL)
            .put("pixel_array",size(c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)))
            .put("active_array",c.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.toShortString() ?: JSONObject.NULL)
            .put("focal_lengths_mm",c.get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let{JSONArray(it.toList())} ?: JSONObject.NULL)
            .put("apertures",c.get(C.LENS_INFO_AVAILABLE_APERTURES)?.let{JSONArray(it.toList())} ?: JSONObject.NULL)
            .put("min_focus_distance_diopters",c.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: JSONObject.NULL)
            .put("af_modes",array(c.get(C.CONTROL_AF_AVAILABLE_MODES)))
            .put("ae_modes",array(c.get(C.CONTROL_AE_AVAILABLE_MODES)))
            .put("awb_modes",array(c.get(C.CONTROL_AWB_AVAILABLE_MODES)))
            .put("ois_modes",array(c.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)))
            .put("video_stabilization_modes",array(c.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)))
            .put("max_digital_zoom",c.get(C.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: JSONObject.NULL)
            .put("request_keys",JSONArray(c.availableCaptureRequestKeys.orEmpty().map{it.name}.sorted()))
            .put("result_keys",JSONArray(c.availableCaptureResultKeys.orEmpty().map{it.name}.sorted()))
            .put("streams",streams(c,C.SCALER_STREAM_CONFIGURATION_MAP))
        if(Build.VERSION.SDK_INT >= 30) o.put("zoom_ratio_range",ranges(c.get(C.CONTROL_ZOOM_RATIO_RANGE)))
        if(Build.VERSION.SDK_INT >= 31) {
            o.put("maximum_resolution_streams",streams(c,C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION))
            o.put("extensions",runCatching {
                val ext=manager.getCameraExtensionCharacteristics(id)
                JSONArray(ext.supportedExtensions.map { e -> JSONObject().put("code",e).put("name",when(e){0->"AUTOMATIC";1->"FACE_RETOUCH";2->"BOKEH";3->"HDR";4->"NIGHT";else->"OTHER"}) })
            }.getOrElse{JSONObject().put("state","UNAVAILABLE").put("reason",it.javaClass.simpleName)})
        } else o.put("extensions",JSONObject().put("state","API_TOO_OLD"))
        o.put("verification", "ADVERTISED_ONLY")
        return o
    }
}
