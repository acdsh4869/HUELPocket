package com.huelpocket.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaoxingSeatScannerTest {

    @Test
    fun extractsRealChaoxingSeatCheckInRedirectUri() {
        val scannerUrl =
            "https://office.chaoxing.com/api/wx/front/apps/reserve/scanner" +
                "?redirect_uri=https%3A%2F%2Foffice.chaoxing.com%2Ffront%2Fthird%2Fapps%2Fseat%2Findex" +
                "%3FfidEnc%3D4a18e12602b24c8c%26num%3D276%26reserveId%3D209708973%26room%3D13473"
        val expected =
            "https://office.chaoxing.com/front/third/apps/seat/index" +
                "?fidEnc=4a18e12602b24c8c&num=276&reserveId=209708973&room=13473"

        assertEquals(
            "Should extract decoded Chaoxing seat check-in redirect_uri",
            expected,
            extractChaoxingScannerRedirectUri(scannerUrl),
        )
    }

    @Test
    fun rejectsUntrustedScannerHostOrOpenRedirect() {
        assertNull(
            "Regular seat index page must not be intercepted as scanner",
            extractChaoxingScannerRedirectUri("https://office.chaoxing.com/front/third/apps/seat/index?fidEnc=abc"),
        )
        assertNull(
            "Non-Chaoxing scanner host must be rejected",
            extractChaoxingScannerRedirectUri(
                "https://evil.com/api/wx/front/apps/reserve/scanner?redirect_uri=https%3A%2F%2Foffice.chaoxing.com%2Fseat",
            ),
        )
        assertNull(
            "Untrusted redirect_uri target must be rejected to prevent open redirect",
            extractChaoxingScannerRedirectUri(
                "https://office.chaoxing.com/api/wx/front/apps/reserve/scanner?redirect_uri=https%3A%2F%2Fevil.com%2Fphish",
            ),
        )
        assertNull(
            "UserInfo @ spoofing in redirect_uri must be rejected",
            extractChaoxingScannerRedirectUri(
                "https://office.chaoxing.com/api/wx/front/apps/reserve/scanner?redirect_uri=https%3A%2F%2Foffice.chaoxing.com%40evil.com%2Fx",
            ),
        )
    }

    @Test
    fun buildsCallbackUrlMatchingScancodeJsProtocol() {
        val redirectWithQuery =
            "https://office.chaoxing.com/front/third/apps/seat/index?fidEnc=4a18e12602b24c8c&num=276&reserveId=209708973&room=13473"
        val qrContent = "https://office.chaoxing.com/front/third/apps/seat/code?id=13473&seatNum=276"
        val callback = buildChaoxingScannerCallbackUrl(redirectWithQuery, qrContent)

        assertTrue("Should append &qrresult= when redirect_uri already has query", callback.contains("&qrresult="))
        assertEquals(
            "Should encode qrresult matching JS encodeURIComponent",
            "$redirectWithQuery&qrresult=https%3A%2F%2Foffice.chaoxing.com%2Ffront%2Fthird%2Fapps%2Fseat%2Fcode%3Fid%3D13473%26seatNum%3D276",
            callback,
        )

        val noQueryRedirect = "https://office.chaoxing.com/front/third/apps/seat/index"
        assertEquals(
            "Should use ?qrresult= and %20 for spaces when no existing query",
            "$noQueryRedirect?qrresult=seat%20276",
            buildChaoxingScannerCallbackUrl(noQueryRedirect, "seat 276"),
        )
    }

    @Test
    fun recognizesTrustedLibraryHosts() {
        assertTrue("office.chaoxing.com is trusted", isLibrarySystemUrl("https://office.chaoxing.com/front/third/apps/seat/code?id=1"))
        assertTrue("zhstsg-jx.5read.com is trusted", isLibrarySystemUrl("https://zhstsg-jx.5read.com/seat"))
        assertFalse("evil.com spoofing chaoxing in query is not trusted", isLibrarySystemUrl("https://evil.com/?r=office.chaoxing.com"))
    }
}
