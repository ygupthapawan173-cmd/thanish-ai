import com.example.omega.DailySchedulePolicy as S
import com.example.autonomous.ReleaseVersionPolicy as R
import java.time.*
fun main() {
    var n=0
    fun test(label:String,ok:Boolean) { check(ok){label}; n++; println("PASS: $label") }
    val zone=ZoneId.of("Asia/Kolkata")
    fun ms(t:String,z:ZoneId=zone)=LocalDateTime.parse(t).atZone(z).toInstant().toEpochMilli()
    test("same day schedule",S.nextMillis(ms("2026-11-27T07:00"),7,30,zone)==ms("2026-11-27T07:30"))
    test("past schedule next day",S.nextMillis(ms("2026-11-27T08:00"),7,30,zone)==ms("2026-11-28T07:30"))
    test("equal time next day",S.nextMillis(ms("2026-11-27T07:30"),7,30,zone)==ms("2026-11-28T07:30"))
    test("invalid time rejected",runCatching{S.nextMillis(0,24,0,zone)}.isFailure)
    val ny=ZoneId.of("America/New_York")
    test("DST uses local wall time",S.nextMillis(ms("2026-03-07T08:00",ny),7,30,ny)==ms("2026-03-08T07:30",ny))
    test("step fingerprint stable", S.fingerprint("abc")=="ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    test("modified steps differ",S.fingerprint("a")!=S.fingerprint("b"))
    test("torch boolean",S.eligible("toggle_flashlight",true)&&!S.eligible("toggle_flashlight","true"))
    test("volume boundaries",S.eligible("set_media_volume",0)&&S.eligible("set_media_volume",100)&&!S.eligible("set_media_volume",101))
    test("sensitive actions blocked",!S.eligible("open_app","app")&&!S.eligible("send_sms",true))
    test("valid V1000 version", R.omegaBuildCode("v1000-build-1642")==1642L)
    test("newer update accepted",R.newerBuild("v1000-build-1643","V1000.642",1642L))
    test("same version rejected",!R.newerBuild("v1000-build-1642","V1000.642",1642L))
    test("downgrade rejected",!R.newerBuild("v1000-build-1641","V1000.642",1642L))
    test("old channel rejected",!R.newerBuild("v113-build-9999","V1000.642",1642L))
    test("leading zero rejected",R.omegaBuildCode("v1000-build-01643")==null)
    test("version upper boundary",R.omegaBuildCode("v1000-build-2100000000")==2100000000L)
    test("overflow rejected",R.omegaBuildCode("v1000-build-2100000001")==null)
    test("suffix rejected",R.omegaBuildCode("v1000-build-1643-beta")==null)
    println("$n/$n schedule and release-version policy checks passed")
}
