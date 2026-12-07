import io.cameraprobe.scanner.ProbePolicy
fun main() {
    val p = ProbePolicy.choose(50, 3200, 1000, 100000000, 100000000, 33333333, 100, 20000000)!!
    check(p.iso == 200 && p.exposureNs == 10000000L && p.frameNs == 33333333L)
    val clamped = ProbePolicy.choose(100, 100, 1000, 5000, 4000, 3000, Int.MAX_VALUE, Long.MAX_VALUE)!!
    check(clamped.iso == 100 && clamped.exposureNs == 4000L && clamped.frameNs == 4000L)
    check(ProbePolicy.choose(0, 100, 1, 20, 20, 0, null, null) == null)
    check(ProbePolicy.choose(1, 100, 20, 100, 10, 0, null, null) == null)
    check(ProbePolicy.choose(1, 100, 1, 100, 10, 11, null, null) == null)
    check(ProbePolicy.match(100, 105) == "MATCH")
    check(ProbePolicy.match(100, 106) == "MISMATCH")
    check(ProbePolicy.match(100, null) == "UNVERIFIED")
    println("PASS: 8 ProbePolicy assertions")
}
