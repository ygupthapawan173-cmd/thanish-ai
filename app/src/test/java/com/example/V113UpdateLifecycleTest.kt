package com.example

import com.example.autonomous.AutoUpdateCheckPolicy as P
import org.junit.Assert.*
import org.junit.Test

class V113UpdateLifecycleTest {
    @Test fun updateTagsRespectActualInstalledVersionCode() {
        val name = "V113 PREMIUM VOICE INTELLIGENCE"
        val policy = com.example.autonomous.ReleaseVersionPolicy
        assertTrue(policy.newerBuild("v113-build-130",name,129L))
        assertFalse(policy.newerBuild("v113-build-130",name,130L))
        assertFalse(policy.newerBuild("v113-build-130",name,131L))
        assertFalse(policy.newerBuild("v113-build-2100000001",name,121L))
        assertTrue(policy.newerBuild("v114",name,130L))
    }
    @Test fun optedInOnlineIdleChecksAreBounded() {
        assertTrue(P.shouldCheck(true,true,false,null,100L))
        assertFalse(P.shouldCheck(false,true,false,null,100L))
        assertFalse(P.shouldCheck(true,false,false,null,100L))
        assertFalse(P.shouldCheck(true,true,true,null,100L))
        assertFalse(P.shouldCheck(true,true,false,100L,101L))
        assertFalse(P.shouldCheck(true,true,false,100L,99L))
        assertTrue(P.shouldCheck(true,true,false,100L,100L+P.INTERVAL_MS))
    }
}
