package com.example

import com.example.voice.AudioCapturePolicy as P
class V100AudioRegressionTest {
 @org.junit.Test fun policies() {
 var n=0
 fun t(b:Boolean) { check(b){"Audio case ${n+1}"};n++ }
 for (read in -5..12) t(P.validPcmRead(read,8)==(read in 2..8 && read%2==0))
 for (count in listOf(-1,0,1,98,99,100,101,Int.MAX_VALUE)) t(P.emptyReadLimit(count)==(count>=100))
 for (s in listOf(Float.NaN,Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY,-1f,0f,.2f,.5f,1f,2f)) t(P.wakeThreshold(s) in .5..0.8)
 t(P.wakeThreshold(.2f)>P.wakeThreshold(1f));t(P.wakeThreshold(Float.NaN)==P.wakeThreshold(.5f))
 for (c in listOf(Double.NaN,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,-.1,0.0,.49,.5,.75,1.0,1.1)) t(P.confidenceAccepted(c,.5)==(c in .5..1.0))
 for (th in listOf(Double.NaN,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,-.1,1.1)) t(!P.confidenceAccepted(.8,th))
 for (enabled in listOf(false,true)) for (verified in listOf(false,true)) t(P.ownerWakeAllowed(enabled,verified)==(!enabled||verified))
 println("$n/$n audio policy checks passed (not feature count)")
}

 @org.junit.Test fun commandSpeechActivityHandlesQuietModulationAndDcNoise() {
    val quiet = com.example.voice.CommandSpeechActivity()
    repeat(20) { check(!quiet.observe(20.0, 0.0)) }
    check(quiet.noiseFloorRms in 20.0..35.0)
    check(listOf(55.0, 78.0, 56.0, 82.0, 57.0, 80.0).count { quiet.observe(it, 0.0) } >= 3)
    repeat(20) { check(!quiet.observe(0.0, 0.0)) }
    val hum = com.example.voice.CommandSpeechActivity()
    repeat(50) { check(!hum.observe(60.0, 0.0)) }
    val dc = com.example.voice.CommandSpeechActivity()
    repeat(10) { check(!dc.observe(1000.0, 1000.0)) }
    val soft = com.example.voice.CommandSpeechActivity()
    repeat(60) { check(!soft.observe(20.0, 0.0)) }
    check(listOf(36.0, 44.0, 36.0, 44.0, 36.0, 44.0).count { soft.observe(it, 0.0) } >= 2)
    val steadySoft = com.example.voice.CommandSpeechActivity()
    repeat(60) { check(!steadySoft.observe(20.0, 0.0)) }
    repeat(30) { check(!steadySoft.observe(40.0, 0.0)) }
    val normal = com.example.voice.CommandSpeechActivity()
    check(normal.observe(160.0, 0.0))
    check(!normal.observe(Double.NaN, 0.0))
    check(!normal.observe(100.0, Double.POSITIVE_INFINITY))
    check(!normal.observe(10.0, 20.0))
    check(!normal.observe(-1.0, 0.0))
    check(!normal.observe(32769.0, 0.0))
 }


 @org.junit.Test fun ownerSpeakerPolicyRejectsUnknownAndCorruptVectors() {
    val p = com.example.voice.OwnerSpeakerPolicy
    val owner = DoubleArray(128) { if (it == 0) 1.0 else 0.0 }
    val owner2 = DoubleArray(128) { when (it) { 0 -> 0.9; 1 -> 0.1; else -> 0.0 } }
    val stranger = DoubleArray(128) { if (it == 2) 1.0 else 0.0 }
    val enrolled = listOf(owner, owner2, owner.copyOf())
    check(p.validEnrollment(enrolled))
    check(p.matches(enrolled, owner))
    check(!p.matches(enrolled, stranger))
    check(!p.matches(enrolled, DoubleArray(128)))
    check(!p.matches(enrolled, DoubleArray(128) { Double.NaN }))
    check(!p.validEnrollment(listOf(owner, owner2, stranger)))
    check(!p.validEnrollment(listOf(owner, owner2)))
    check(!p.matches(enrolled, DoubleArray(64) { 1.0 }))
 }

 @org.junit.Test fun ownerInterruptionWindowIsBoundedAndRequiresSpeechEvidence() {
    val window = com.example.voice.OwnerInterruptionWindow()
    val pcm = ByteArray(640) { 1 }
    repeat(200) { check(window.offer(pcm, pcm.size, 200f) == null) }
    repeat(151) { check(window.offer(pcm, pcm.size, 1200f) == null) }
    check(window.offer(pcm, pcm.size, 1200f)?.size == 96_000)
    repeat(3) { check(window.offer(pcm, pcm.size, 1200f) == null) }
    window.reset()
    repeat(200) { check(window.offer(pcm, pcm.size, 0f) == null) }
    repeat(3) { check(window.offer(pcm, pcm.size, 1200f) == null) }
    repeat(149) { check(window.offer(pcm, pcm.size, 0f) == null) }
    check(window.offer(pcm, 641, 1200f) == null)
 }

}
