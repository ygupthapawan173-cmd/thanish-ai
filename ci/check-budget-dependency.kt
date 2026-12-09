import com.example.ai.CostProtectionPolicy as B
import com.example.ai.OfflineUnitConverter as U
import com.example.ai.ZeroPaidCreditsPolicy as Z
fun main() {
    var n=0
    fun test(ok:Boolean) { check(ok) { "case ${n+1} failed" }; n++ }
    for (zero in listOf(false,true)) for (free in listOf(false,true)) {
        test(Z.allowsPaidGateway(zero,free)==(!zero||free))
    }
    test(!Z.allowsPaidCloudVoice(true)); test(Z.allowsPaidCloudVoice(false))
    test(B.evaluateRequest(0,0.0,0.0,true).allowed)
    test(B.evaluateRequest(B.FREE_MAX_DAILY_REQUESTS-1,0.0,0.0,true).allowed)
    test(!B.evaluateRequest(B.FREE_MAX_DAILY_REQUESTS,0.0,0.0,true).allowed)
    test(!B.evaluateRequest(-1,0.0,0.0,true).allowed)
    test(!B.evaluateRequest(0,Double.NaN,0.0,true).allowed)
    test(!B.evaluateRequest(0,Double.POSITIVE_INFINITY,0.0,true).allowed)
    test(!B.evaluateRequest(0,-1.0,0.0,true).allowed)
    test(!B.evaluateRequest(1,2.0,2.0,false).allowed)
    test(B.evaluateRequest(1,1.0,2.0,false).allowed)
    test(U.convert("2 km to m")=="2 km ≈ 2000 m"); test(U.convert("convert 1 in to cm")=="1 in ≈ 2.54 cm"); test(U.convert("1 kg లోకి g")=="1 kg ≈ 1000 g"); test(U.convert("1 kg to km")==null); test(U.convert("1 usd to inr")==null); test(U.convert("1 hr in min")=="1 hr ≈ 60 min")
    println("$n/$n free-credit, request-limit and offline converter checks passed")
}
