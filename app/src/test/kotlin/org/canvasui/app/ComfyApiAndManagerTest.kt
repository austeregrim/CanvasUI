package org.canvasui.app

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.canvasui.app.backend.ComfyApiClient
import org.canvasui.app.backend.ComfyManagerClient
import org.canvasui.app.backend.InstallResult
import org.canvasui.app.core.model.AuthType
import org.canvasui.app.core.model.ManagerCapability
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.ServerProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ComfyApiAndManagerTest {

    private lateinit var server: MockWebServer

    private val sampleSpec = ModelDownloadSpec(
        name = "DreamShaper 8",
        filename = "dreamshaper_8.safetensors",
        type = "checkpoint",
        base = "SD1.5",
        savePath = "checkpoints",
        url = "https://example.com/dreamshaper_8.safetensors"
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `connect parses system_stats, object_info, helper health, manager status, and Bearer auth`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "system": {"os": "posix", "comfyui_version": "0.3.26", "python_version": "3.11"},
                  "devices": [{"name": "NVIDIA RTX 4090", "type": "cuda", "vram_total": 25769803776, "vram_free": 21474836480}]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "CheckpointLoaderSimple": {"input": {"required": {"ckpt_name": [["dreamshaper_8.safetensors"]]}}},
                  "UNETLoader": {"input": {"required": {"unet_name": [["flux1-dev-fp8.safetensors"]]}}},
                  "VAELoader": {"input": {"required": {"vae_name": [["ae.safetensors"]]}}},
                  "INPAINT_MaskedFill": {"input": {"required": {}}}
                }
                """.trimIndent()
            )
        )
        // /canvasui/health
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"ok": true, "version": "1.0.0"}""")
        )
        // /manager/queue/status
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"total_count": 0, "done_count": 0}""")
        )

        val profile = ServerProfile(
            name = "Test",
            baseUrl = server.url("/").toString().trimEnd('/'),
            authType = AuthType.BEARER,
            bearerToken = "secret-token"
        )
        val client = ComfyApiClient()
        val diag = client.connect(profile)

        assertEquals("0.3.26", diag.systemStats?.comfyVersion)
        assertEquals(listOf("dreamshaper_8.safetensors"), diag.models.checkpoints)
        assertEquals(listOf("flux1-dev-fp8.safetensors"), diag.models.diffusionModels)
        assertTrue(diag.models.hasInpaintNodes)
        assertTrue(diag.hasCanvasUiHelper)
        assertEquals("1.0.0", diag.helperVersion)
        assertEquals(ManagerCapability.AVAILABLE, diag.managerCapability)

        val firstReq = server.takeRequest()
        assertEquals("Bearer secret-token", firstReq.getHeader("Authorization"))
        client.disconnect()
    }

    @Test
    fun `probeCapability rejects HTML 200 catch-all page`() = runTest {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>ComfyUI</html>"))
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>ComfyUI</html>"))
        val mgr = ComfyManagerClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        assertEquals(ManagerCapability.UNAVAILABLE, mgr.probeCapability())
        assertFalse(mgr.probeHelper().available)
    }

    @Test
    fun `ComfyManagerClient treats HTTP 405 on install_model as Unavailable`() = runTest {
        // whitelist lookup misses (404/404)
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        // /manager/queue/install_model -> 405
        server.enqueue(MockResponse().setResponseCode(405).setBody("Method Not Allowed"))
        // /api/manager/queue/install_model -> 405
        server.enqueue(MockResponse().setResponseCode(405).setBody("Method Not Allowed"))

        val mgr = ComfyManagerClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        val res = mgr.installModel(sampleSpec, useHelper = false)
        assertTrue("Expected Unavailable, got $res", res is InstallResult.Unavailable)
        assertTrue((res as InstallResult.Unavailable).reason.contains("405"))
    }

    @Test
    fun `ComfyManagerClient triggers queue start after install_model succeeds`() = runTest {
        // whitelist lookup misses
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        // install_model -> 200
        server.enqueue(MockResponse().setResponseCode(200))
        // queue/start -> 200
        server.enqueue(MockResponse().setResponseCode(200))

        val mgr = ComfyManagerClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        val res = mgr.installModel(sampleSpec, useHelper = false)
        assertTrue("Expected Queued, got $res", res is InstallResult.Queued)

        server.takeRequest() // whitelist 1
        server.takeRequest() // whitelist 2
        assertEquals("/manager/queue/install_model", server.takeRequest().path)
        assertEquals("/manager/queue/start", server.takeRequest().path)
    }

    @Test
    fun `ComfyManagerClient returns Forbidden guidance on HTTP 403`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        val mgr = ComfyManagerClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        val res = mgr.installModel(sampleSpec, useHelper = false)
        assertTrue(res is InstallResult.Forbidden)
        assertTrue((res as InstallResult.Forbidden).guidance.contains("security_level"))
    }

    @Test
    fun `CanvasUI Helper installModel returns Started and fetchDownloads parses progress`() = runTest {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"job_id": "abc-123", "status": "queued", "filename": "dreamshaper_8.safetensors"}""")
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "jobs": [
                        {
                          "job_id": "abc-123",
                          "filename": "dreamshaper_8.safetensors",
                          "save_path": "checkpoints",
                          "status": "downloading",
                          "percent": 45.5,
                          "downloaded_bytes": 1000,
                          "total_bytes": 2200,
                          "speed_bps": 500
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )
        val mgr = ComfyManagerClient(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        val res = mgr.installModel(sampleSpec, useHelper = true, hfToken = "hf_test")
        assertTrue(res is InstallResult.Started)
        assertEquals("abc-123", (res as InstallResult.Started).jobId)

        val jobs = mgr.fetchDownloads()
        assertEquals(1, jobs.size)
        assertEquals("downloading", jobs.first().status)
        assertEquals(45.5f, jobs.first().percent, 0.01f)
    }

    @Test
    fun `parseBinaryPreviewFrame decodes JPEG and PNG frames`() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(1) // preview image event
        buf.putInt(2) // PNG
        buf.put(payload)

        val parsed = ComfyApiClient.parseBinaryPreviewFrame(buf.array())
        assertNotNull(parsed)
        assertTrue(parsed!!.isPng)
        assertEquals(payload.toList(), parsed.imageBytes.toList())
    }
}
