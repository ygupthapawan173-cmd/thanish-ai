package com.example

import com.example.autonomous.AutoUpdateCheckPolicy as P
import org.junit.Assert.*
import org.junit.Test

class V113UpdateLifecycleTest {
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
