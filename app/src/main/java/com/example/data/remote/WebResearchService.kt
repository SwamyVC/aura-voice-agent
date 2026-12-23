package com.example.data.remote

import com.example.data.model.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ResearchResult(
    val query: String,
    val summary: String,
    val sources: List<String>
)

/**
 * Real web research helper backed by public Wikipedia OpenSearch & Summary REST APIs.
 * No API key required and zero mocked content.
 */
class WebResearchService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private suspend fun executeCancellable(request: Request): Pair<Int, String> =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val body = try {
                            resp.body?.string().orEmpty()
                        } catch (_: Exception) {
                            ""
                        }
                        if (cont.isActive) cont.resume(resp.code to body)
                    }
                }
            })
        }

    suspend fun search(
        query: String,
        language: AppLanguage = AppLanguage.ENGLISH
    ): Result<ResearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty search query."))
        }

        val detected = AppLanguage.detectFromText(cleanQuery, fallback = language)
        val subdomains = when (detected) {
            AppLanguage.HINDI -> listOf("hi", "en")
            AppLanguage.KANNADA -> listOf("kn", "en")
            AppLanguage.ENGLISH -> listOf("en")
        }

        try {
            var chosenSubdomain = "en"
            var titles: List<String> = emptyList()
            var urls: List<String> = emptyList()

            for (sub in subdomains) {
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val searchUrl = "https://$sub.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=3&namespace=0&format=json"
                val req = Request.Builder()
                    .url(searchUrl)
                    .header("User-Agent", "AuraVoiceAI/2.0 (Android Research Module)")
                    .build()

                val (code, body) = executeCancellable(req)
                if (code !in 200..299) {
                    if (sub == subdomains.last() && titles.isEmpty()) {
                        return@withContext Result.failure(Exception("Web search failed (HTTP $code)."))
                    }
                    continue
                }
                val root = JSONArray(body)
                val titleArr = root.optJSONArray(1) ?: JSONArray()
                val urlArr = root.optJSONArray(3) ?: JSONArray()
                val tList = mutableListOf<String>()
                val uList = mutableListOf<String>()
                for (i in 0 until titleArr.length()) {
                    tList.add(titleArr.optString(i))
                    val u = urlArr.optString(i)
                    if (u.startsWith("https://")) uList.add(u)
                }
                if (tList.isNotEmpty()) {
                    chosenSubdomain = sub
                    titles = tList
                    urls = uList
                    break
                }
            }

            if (titles.isEmpty()) {
                return@withContext Result.success(
                    ResearchResult(
                        query = cleanQuery,
                        summary = "No direct reference articles were found for '$cleanQuery'.",
                        sources = emptyList()
                    )
                )
            }

            val topTitle = URLEncoder.encode(titles.first().replace(" ", "_"), "UTF-8")
            val summaryUrl = "https://$chosenSubdomain.wikipedia.org/api/rest_v1/page/summary/$topTitle"
            val summaryReq = Request.Builder()
                .url(summaryUrl)
                .header("User-Agent", "AuraVoiceAI/2.0 (Android Research Module)")
                .build()

            val (sCode, sBody) = executeCancellable(summaryReq)
            val extract = if (sCode in 200..299 && sBody.isNotBlank()) {
                val obj = JSONObject(sBody)
                obj.optString("extract").take(1400)
            } else {
                ""
            }

            val sanitized = extract
                .replace(Regex("<[^>]*>"), "")
                .trim()
                .ifBlank { "Found matching references: ${titles.joinToString(", ")}." }

            Result.success(
                ResearchResult(
                    query = cleanQuery,
                    summary = "${titles.first()}: $sanitized",
                    sources = urls.distinct()
                )
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception("Research lookup failed: ${e.localizedMessage ?: "Network unavailable"}"))
        }
    }
}
