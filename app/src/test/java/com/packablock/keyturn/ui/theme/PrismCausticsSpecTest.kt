package com.packablock.keyturn.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrismCausticsSpecTest {

    private val viewports = listOf(
        375f to 667f,
        390f to 844f,
        412f to 915f,
        1024f to 768f,
    )

    private fun loadAssetSpec(): PrismCausticsSpec {
        val projectRoot = File(System.getProperty("user.dir") ?: ".")
        val specFile = File(projectRoot, "src/main/assets/prism-caustics.json")
        assertTrue("Expected ${specFile.absolutePath} to exist", specFile.exists())
        return PrismCausticsSpec.fromJson(specFile.readText(Charsets.UTF_8))
    }

    @Test
    fun assetSpecMatchesDefaultAndSchemaInvariants() {
        val parsed = loadAssetSpec()
        assertEquals("1.0.0", parsed.version)
        assertEquals(7, parsed.rays.size)
        assertEquals(7, parsed.gaussianLayers.size)
        assertEquals(PrismCausticsSpec.Default, parsed)
    }

    @Test
    fun allRaysStayInViewportAcrossTabsAndScreenSizes() {
        val spec = loadAssetSpec()
        for ((width, height) in viewports) {
            for (page in listOf(0f, 1f, 2f, 3f)) {
                for (ray in spec.rays) {
                    val seg = spec.projectRay(ray, page, width, height)
                    assertTrue(
                        "Ray ${ray.id} left viewport ${width}x$height at page=$page ($seg)",
                        spec.segmentIntersectsViewport(seg, width, height),
                    )
                }
            }
        }
    }

    @Test
    fun resolutionWidthScaleClampsAndMatchesReference() {
        val spec = loadAssetSpec()
        assertEquals(1.0f, spec.resolutionWidthScale(390f), 1e-5f)
        assertEquals(spec.motion.minWidthScale, spec.resolutionWidthScale(200f), 1e-5f)
        assertEquals(spec.motion.maxWidthScale, spec.resolutionWidthScale(1400f), 1e-5f)
        assertTrue(spec.resolutionWidthScale(375f) < spec.resolutionWidthScale(412f))
        assertTrue(spec.resolutionWidthScale(412f) < spec.resolutionWidthScale(768f))
    }
}
