package org.clarestelle.cpython.packages

import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PyPiJsonClientTest {
    @Test
    fun parsesProjectMetadataAndAllReleaseFiles() {
        val transport = FakeTransport(
            PyPiHttpResponse(
                200,
                """
                {
                  "info": {
                    "name": "Example_Pkg",
                    "version": "2.1.0",
                    "summary": "Example package",
                    "requires_python": ">=3.10",
                    "requires_dist": ["requests>=2"],
                    "project_urls": {"Source": "https://example.invalid/source"}
                  },
                  "urls": [{
                    "filename": "example_pkg-2.1.0-py3-none-any.whl",
                    "packagetype": "bdist_wheel",
                    "python_version": "py3",
                    "url": "https://files.pythonhosted.org/example.whl",
                    "digests": {"sha256": "abc123"},
                    "size": 1234,
                    "requires_python": ">=3.10",
                    "yanked": false
                  }],
                  "releases": {
                    "2.0.0": [{
                      "filename": "example_pkg-2.0.0.tar.gz",
                      "packagetype": "sdist",
                      "python_version": "source",
                      "url": "https://files.pythonhosted.org/example.tar.gz",
                      "digests": {"sha256": "def456"},
                      "size": 456,
                      "requires_python": null,
                      "yanked": true
                    }]
                  }
                }
                """.trimIndent()
            )
        )

        val result = PyPiJsonClient(transport).getProject("Example_Pkg")

        assertEquals("Example_Pkg", result.info.name)
        assertEquals("2.1.0", result.info.version)
        assertEquals(">=3.10", result.info.requiresPython)
        assertEquals(listOf("requests>=2"), result.info.requiresDist)
        assertEquals("https://example.invalid/source", result.info.projectUrls["Source"])
        assertEquals("example_pkg-2.1.0-py3-none-any.whl", result.latestFiles.single().filename)
        assertEquals(1234L, result.latestFiles.single().size)
        assertEquals(true, result.releases["2.0.0"]?.single()?.yanked)
        assertEquals("https://pypi.org/pypi/Example_Pkg/json", transport.requestedUrl)
    }

    @Test
    fun requestsAnExplicitVersionAndEncodesItsPathSegment() {
        val transport = FakeTransport(PyPiHttpResponse(200, minimalProjectJson()))
        PyPiJsonClient(transport).getRelease("demo-pkg", "1.0+android")

        assertEquals(
            "https://pypi.org/pypi/demo-pkg/1.0%2Bandroid/json",
            transport.requestedUrl
        )
    }

    @Test
    fun usesConfiguredHttpsApiRootAndNormalizesTrailingSlash() {
        val transport = FakeTransport(PyPiHttpResponse(200, minimalProjectJson()))
        PyPiJsonClient(transport, apiRoot = "https://packages.example.org/custom/pypi/")
            .getProject("demo")

        assertEquals(
            "https://packages.example.org/custom/pypi/demo/json",
            transport.requestedUrl
        )
    }

    @Test
    fun rejectsInsecureOrMalformedApiRootsBeforeNetworkAccess() {
        val transport = FakeTransport(PyPiHttpResponse(200, minimalProjectJson()))

        assertFailsWith<IllegalArgumentException> {
            PyPiJsonClient(transport, apiRoot = "http://packages.example.org/pypi")
        }
        assertFailsWith<IllegalArgumentException> {
            PyPiJsonClient(transport, apiRoot = "https://user:secret@packages.example.org/pypi")
        }
        assertFailsWith<IllegalArgumentException> {
            PyPiJsonClient(transport, apiRoot = "https://packages.example.org/pypi?token=secret")
        }
        assertEquals(null, transport.requestedUrl)
    }

    @Test
    fun forwardsConfiguredConnectAndReadTimeoutsToTransport() {
        val transport = FakeTransport(PyPiHttpResponse(200, minimalProjectJson()))
        PyPiJsonClient(
            transport,
            connectTimeoutMs = 30_000,
            readTimeoutMs = 45_000
        ).getProject("demo")

        assertEquals(30_000, transport.requestedConnectTimeoutMs)
        assertEquals(45_000, transport.requestedReadTimeoutMs)
    }

    @Test
    fun preservesPyPiHttpStatusAndErrorMessage() {
        val transport = FakeTransport(PyPiHttpResponse(404, """{"message":"Not Found"}"""))

        val failure = assertFailsWith<PyPiApiException> {
            PyPiJsonClient(transport).getProject("missing-package")
        }

        assertEquals(404, failure.statusCode)
        assertTrue(failure.message.orEmpty().contains("Not Found"))
    }

    @Test
    fun rejectsMalformedAndStructurallyInvalidJson() {
        val malformed = FakeTransport(PyPiHttpResponse(200, "{not-json"))
        val malformedFailure = assertFailsWith<java.io.IOException> {
            PyPiJsonClient(malformed).getProject("demo")
        }
        assertTrue(malformedFailure.message.orEmpty().contains("parse PyPI JSON"))

        val missingInfo = FakeTransport(PyPiHttpResponse(200, """{"urls":[]}"""))
        val structureFailure = assertFailsWith<java.io.IOException> {
            PyPiJsonClient(missingInfo).getProject("demo")
        }
        assertTrue(structureFailure.message.orEmpty().contains("missing 'info'"))
    }

    @Test
    fun rejectsInvalidProjectAndVersionPathSegmentsBeforeNetworkAccess() {
        val transport = FakeTransport(PyPiHttpResponse(200, minimalProjectJson()))
        val client = PyPiJsonClient(transport)

        assertFailsWith<IllegalArgumentException> { client.getProject("../demo") }
        assertFailsWith<IllegalArgumentException> { client.getRelease("demo", "../1.0") }
        assertEquals(null, transport.requestedUrl)
    }

    @Test
    fun rejectsEmptyPayloadAndInvalidReleaseFields() {
        val empty = FakeTransport(PyPiHttpResponse(200, " "))
        assertFailsWith<IllegalArgumentException> {
            PyPiJsonClient(empty).getProject("demo")
        }

        val invalidSize = FakeTransport(
            PyPiHttpResponse(
                200,
                minimalProjectJson().replace("\"size\":1", "\"size\":-1")
            )
        )
        val failure = assertFailsWith<java.io.IOException> {
            PyPiJsonClient(invalidSize).getProject("demo")
        }
        assertTrue(failure.message.orEmpty().contains("negative size"))
    }

    private fun minimalProjectJson() = """
        {
          "info": {"name":"demo","version":"1.0"},
          "urls": [{
            "filename":"demo-1.0-py3-none-any.whl",
            "packagetype":"bdist_wheel",
            "python_version":"py3",
            "url":"https://files.pythonhosted.org/demo.whl",
            "digests":{"sha256":"abc"},
            "size":1
          }],
          "releases": {}
        }
    """.trimIndent()

    private class FakeTransport(
        private val response: PyPiHttpResponse
    ) : PyPiHttpTransport {
        var requestedUrl: String? = null
            private set
        var requestedConnectTimeoutMs: Int = 0
            private set
        var requestedReadTimeoutMs: Int = 0
            private set

        override fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiHttpResponse {
            requestedUrl = url.toString()
            requestedConnectTimeoutMs = connectTimeoutMs
            requestedReadTimeoutMs = readTimeoutMs
            assertTrue(connectTimeoutMs > 0)
            assertTrue(readTimeoutMs > 0)
            return response
        }
    }
}
