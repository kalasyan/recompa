package io.github.kalasyan.recompa.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var cache: File
    private lateinit var repository: CatalogRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cache = File(temp.root, "catalog/index.json")
        repository = CatalogRepository(listOf(server.url("/index.json").toString()), cache)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a 304 keeps the catalog and sends the saved ETag`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        val first = repository.load()
        assertEquals("\"one\"", first.etag)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(MockResponse().setResponseCode(304))
        val result = repository.refresh(first.etag)

        assertTrue(result is CatalogRefreshResult.NotModified)
        assertEquals("\"one\"", server.takeRequest().getHeader("If-None-Match"))
        assertTrue(cache.readText().contains("\"id\": \"one\""))
    }

    @Test
    fun `a 200 replaces the catalog and returns its ETag`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        val first = repository.load()
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(response(200, "two", catalog("two")))
        val result = repository.refresh(first.etag)

        assertTrue(result is CatalogRefreshResult.Updated)
        val updated = result as CatalogRefreshResult.Updated
        assertEquals("\"two\"", updated.catalog.etag)
        assertEquals("two", updated.catalog.index.ports.single().id)
        assertEquals("\"one\"", server.takeRequest().getHeader("If-None-Match"))
        assertTrue(cache.readText().contains("\"id\": \"two\""))
    }

    @Test
    fun `a failed check keeps the cached catalog`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        val first = repository.load()

        server.enqueue(MockResponse().setResponseCode(503))
        val result = repository.refresh(first.etag)

        assertTrue(result is CatalogRefreshResult.Failed)
        assertTrue(cache.readText().contains("\"id\": \"one\""))
    }

    @Test
    fun `opening again asks with the kept ETag and uses the copy on disk`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        repository.load()
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304))
        val again = reopened().load()

        assertEquals("\"one\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals("one", again.index.ports.single().id)
        assertEquals(CatalogSource.NETWORK, again.source)
        assertEquals("\"one\"", again.etag)
    }

    @Test
    fun `a changed catalog replaces the copy and its ETag when opening again`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        repository.load()
        server.enqueue(response(200, "two", catalog("two")))
        assertEquals("two", reopened().load().index.ports.single().id)
        server.takeRequest()
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304))
        assertEquals("two", reopened().load().index.ports.single().id)
        assertEquals("\"two\"", server.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun `a damaged copy is downloaded again after a 304`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        repository.load()
        server.takeRequest()
        cache.writeText("{")

        server.enqueue(MockResponse().setResponseCode(304))
        server.enqueue(response(200, "one", catalog("one")))
        assertEquals("one", reopened().load().index.ports.single().id)
        assertEquals("\"one\"", server.takeRequest().getHeader("If-None-Match"))
        assertNull(server.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun `a copy without an ETag is asked for in full`() = runBlocking {
        cache.parentFile!!.mkdirs()
        cache.writeText(catalog("old"))

        server.enqueue(MockResponse().setBody(catalog("one")))
        assertEquals("one", repository.load().index.ports.single().id)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(response(200, "two", catalog("two")))
        reopened().load()
        assertNull(server.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun `an answer that is not a catalog keeps the copy and its ETag`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        val first = repository.load()
        server.takeRequest()

        server.enqueue(response(200, "bad", "<html>"))
        assertTrue(repository.refresh(first.etag) is CatalogRefreshResult.Failed)
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(304))
        assertEquals("one", reopened().load().index.ports.single().id)
        assertEquals("\"one\"", server.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun `without a connection the copy on disk keeps its ETag`() = runBlocking {
        server.enqueue(response(200, "one", catalog("one")))
        repository.load()

        server.enqueue(MockResponse().setResponseCode(503))
        val offline = reopened().load()
        assertEquals(CatalogSource.CACHE, offline.source)
        assertEquals("\"one\"", offline.etag)
    }

    private fun reopened() = CatalogRepository(listOf(server.url("/index.json").toString()), cache)

    private fun response(code: Int, etag: String, body: String) = MockResponse()
        .setResponseCode(code)
        .setHeader("ETag", "\"$etag\"")
        .setBody(body)

    private fun catalog(id: String) = """
        {
          "schema_version": 1,
          "generated_at": "2026-11-18T00:00:00Z",
          "ports": [{
            "id": "$id", "name": "$id", "game": "$id",
            "original_platform": "other", "type": "source-port",
            "forks": [], "requirements": {"abi": [], "min_sdk": 26}
          }]
        }
    """.trimIndent()
}
