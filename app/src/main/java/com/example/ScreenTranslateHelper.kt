package com.example

import android.content.Context
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.annotation.VisibleForTesting
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Performs 100% free screen & phrase translation:
 * - Primary Fast Mode (`preferOnline = true`): Instant HTTP translation via Google Translate's official
 *   Web / Chrome-extension endpoint (`clients5.google.com/translate_a/t?client=dict-chrome-ex`,
 *   falling back to `translate.googleapis.com/translate_a/single?client=webapp`).
 * - Offline Fallback Mode (for explicit Offline Translate only): On-device Google ML Kit Translation.
 */
class ScreenTranslateHelper(
    private val languageIdClientFactory: () -> LanguageIdentifier = DEFAULT_LANGUAGE_ID_FACTORY,
    private val translatorFactory: (sourceCode: String, targetCode: String) -> Translator = DEFAULT_TRANSLATOR_FACTORY,
    private val translateBlockFn: (suspend (sourceCode: String, targetCode: String, text: String, onDownloadStarted: () -> Unit) -> String)? = null,
    private val identifyLanguageFn: (suspend (text: String) -> String)? = null,
    private val onlineTranslateFn: (suspend (targetCode: String, text: String) -> Pair<String, String>?)? = null
) {

    data class TranslationResult(
        val originalText: String,
        val translatedText: String,
        val sourceLanguageTag: String,
        val targetLanguageTag: String
    )

    data class TranslatedNode(
        val node: SmartDotAccessibilityService.ScreenTextNode,
        val result: TranslationResult
    )

    data class AutoTranslateOutcome(
        val result: TranslationResult,
        val usedOnline: Boolean
    )

    data class UnifiedRegionTranslation(
        val nodes: List<TranslatedNode>,
        val combinedTranslatedText: String,
        val targetLanguageTag: String,
        val usedOnline: Boolean
    )

    private val usesDefaultLanguageIdFactory = (languageIdClientFactory === DEFAULT_LANGUAGE_ID_FACTORY)
    private val usesDefaultTranslatorFactory = (translatorFactory === DEFAULT_TRANSLATOR_FACTORY)
    private val instanceLanguageIdentifier: LanguageIdentifier by lazy(languageIdClientFactory)
    private val instanceTranslators = ConcurrentHashMap<String, Translator>()
    private val instanceDownloadedPairs = ConcurrentHashMap.newKeySet<String>()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    internal fun hasCustomOnlineTranslator(): Boolean = onlineTranslateFn != null

    suspend fun translateSingleText(
        text: String,
        targetLanguageName: String,
        preferOnline: Boolean = true,
        onModelDownloading: () -> Unit = {}
    ): String {
        return translateTextDetailed(
            text = text,
            targetLanguageName = targetLanguageName,
            autoFlipIfSameAsTarget = false,
            preferOnline = preferOnline,
            onModelDownloading = onModelDownloading
        ).translatedText
    }

    suspend fun translateNodesBulk(
        nodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        targetLanguageName: String,
        preferOnline: Boolean = true,
        onModelDownloading: () -> Unit = {}
    ): List<TranslatedNode> = coroutineScope {
        if (nodes.isEmpty()) return@coroutineScope emptyList()

        val validNodes = nodes.mapNotNull { node ->
            val clean = node.text.trim()
            if (clean.isEmpty()) null else node to clean
        }
        if (validNodes.isEmpty()) return@coroutineScope emptyList()

        val uniqueTexts = validNodes.map { it.second }.distinct()
        val cache = ConcurrentHashMap<String, TranslationResult>(uniqueTexts.size)
        val notifiedDownloading = AtomicBoolean(false)
        val notifyOnce: () -> Unit = {
            if (notifiedDownloading.compareAndSet(false, true)) {
                onModelDownloading()
            }
        }

        val requestedTargetCode = resolveTargetLanguageCode(targetLanguageName)
        val nonTranslatableTexts = uniqueTexts.filter { !hasTranslatableLetters(it) }
        for (nonText in nonTranslatableTexts) {
            cache[nonText] = TranslationResult(
                originalText = nonText,
                translatedText = nonText,
                sourceLanguageTag = requestedTargetCode,
                targetLanguageTag = requestedTargetCode
            )
        }
        val translatableTexts = uniqueTexts.filter { hasTranslatableLetters(it) }

        if (preferOnline) {
            // Translate all unique screen items concurrently without triggering rate-limit bursts
            val concurrencyGate = Semaphore(3)
            translatableTexts.map { unique ->
                async(Dispatchers.Default) {
                    concurrencyGate.withPermit {
                        val res = translateTextDetailed(
                            text = unique,
                            targetLanguageName = targetLanguageName,
                            autoFlipIfSameAsTarget = true,
                            preferOnline = true,
                            onModelDownloading = notifyOnce
                        )
                        cache[unique] = res
                    }
                }
            }.awaitAll()
        } else {
            for (unique in translatableTexts) {
                cache[unique] = translateTextDetailed(
                    text = unique,
                    targetLanguageName = targetLanguageName,
                    autoFlipIfSameAsTarget = true,
                    preferOnline = false,
                    onModelDownloading = notifyOnce
                )
            }
        }

        validNodes.mapNotNull { (node, clean) ->
            val res = cache[clean] ?: return@mapNotNull null
            TranslatedNode(node = node, result = res)
        }
    }

    suspend fun translateTextDetailed(
        text: String,
        targetLanguageName: String,
        autoFlipIfSameAsTarget: Boolean = true,
        preferOnline: Boolean = true,
        onModelDownloading: () -> Unit = {}
    ): TranslationResult = withContext(Dispatchers.Default) {
        val clean = text.trim()
        val requestedTargetCode = resolveTargetLanguageCode(targetLanguageName)
        if (clean.isEmpty() || !hasTranslatableLetters(clean)) {
            return@withContext TranslationResult(clean, clean, requestedTargetCode, requestedTargetCode)
        }

        // Fast primary path: instant online translation with zero model download wait
        if (preferOnline) {
            val onlineAttempt = runCatching {
                translateOnlineWithAutoFlip(clean, requestedTargetCode, autoFlipIfSameAsTarget)
            }.getOrNull()

            if (onlineAttempt != null && onlineAttempt.translatedText.isNotBlank()) {
                return@withContext onlineAttempt
            }
        }

        // Fallback (or explicit Offline mode): on-device ML Kit Translation
        val sourceCode = detectSourceLanguageCode(clean, fallbackTargetCode = requestedTargetCode)
        val effectiveTargetCode = if (autoFlipIfSameAsTarget && sourceCode == requestedTargetCode) {
            if (requestedTargetCode == TranslateLanguage.ENGLISH) {
                TranslateLanguage.HINDI
            } else {
                TranslateLanguage.ENGLISH
            }
        } else {
            requestedTargetCode
        }

        if (sourceCode == effectiveTargetCode) {
            return@withContext TranslationResult(clean, clean, sourceCode, effectiveTargetCode)
        }

        val translated = translateWithClient(sourceCode, effectiveTargetCode, clean, onModelDownloading)
        TranslationResult(
            originalText = clean,
            translatedText = translated.ifBlank { clean },
            sourceLanguageTag = sourceCode,
            targetLanguageTag = effectiveTargetCode
        )
    }

    private suspend fun translateOnlineWithAutoFlip(
        clean: String,
        requestedTargetCode: String,
        autoFlipIfSameAsTarget: Boolean
    ): TranslationResult? {
        val firstPass = performOnlineRequest(requestedTargetCode, clean) ?: return null
        val (firstTranslated, detectedSrc) = firstPass

        if (autoFlipIfSameAsTarget && detectedSrc.equals(requestedTargetCode, ignoreCase = true)) {
            val flippedTarget = if (requestedTargetCode == TranslateLanguage.ENGLISH) {
                TranslateLanguage.HINDI
            } else {
                TranslateLanguage.ENGLISH
            }
            val secondPass = performOnlineRequest(flippedTarget, clean)
            if (secondPass != null) {
                return TranslationResult(
                    originalText = clean,
                    translatedText = secondPass.first.ifBlank { clean },
                    sourceLanguageTag = detectedSrc.ifBlank { requestedTargetCode },
                    targetLanguageTag = flippedTarget
                )
            }
        }

        return TranslationResult(
            originalText = clean,
            translatedText = firstTranslated.ifBlank { clean },
            sourceLanguageTag = detectedSrc.ifBlank { "auto" },
            targetLanguageTag = requestedTargetCode
        )
    }

    private fun executeGetTranslate(
        url: String,
        parser: (String) -> Pair<String, String>?
    ): Pair<String, String>? {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", CHROME_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                parser(body)
            }
        }.getOrNull()?.takeIf { it.first.isNotBlank() }
    }

    private fun executePostGtxTranslate(
        targetCode: String,
        cleanText: String
    ): Pair<String, String>? {
        return runCatching {
            val formBody = FormBody.Builder()
                .add("client", "gtx")
                .add("sl", "auto")
                .add("tl", targetCode)
                .add("dt", "t")
                .add("q", cleanText)
                .build()
            val request = Request.Builder()
                .url(GTX_POST_BASE_URL)
                .header("User-Agent", CHROME_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .post(formBody)
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                parseGoogleFreeTranslateJson(body)
            }
        }.getOrNull()?.takeIf { it.first.isNotBlank() }
    }

    private suspend fun performOnlineRequest(targetCode: String, text: String): Pair<String, String>? {
        onlineTranslateFn?.let { fn ->
            return fn(targetCode, text)
        }

        return withContext(Dispatchers.IO) {
            val cleanText = text.trim()
            if (cleanText.isEmpty()) return@withContext null

            val isLargePayload = cleanText.length > 1500 || cleanText.count { it == '\n' } >= 12
            if (isLargePayload) {
                executePostGtxTranslate(targetCode, cleanText)?.let { return@withContext it }
            }

            // Primary: Official Google Translate Chrome-extension neural web engine endpoint
            executeGetTranslate(
                url = buildOfficialWebTranslateUrl(targetCode, cleanText),
                parser = ::parseClients5TranslateJson
            )?.let { return@withContext it }

            // Secondary: Google Translate open GTX endpoint (does not require tk= hash; supports GET + POST)
            executeGetTranslate(
                url = buildGtxTranslateUrl(targetCode, cleanText),
                parser = ::parseGoogleFreeTranslateJson
            )?.let { return@withContext it }

            executePostGtxTranslate(targetCode, cleanText)?.let { return@withContext it }

            // Tertiary: Google Translate webapp single endpoint with Chrome User-Agent
            executeGetTranslate(
                url = buildWebappFallbackTranslateUrl(targetCode, cleanText),
                parser = ::parseGoogleFreeTranslateJson
            )?.let { return@withContext it }

            // Brief retry for transient HTTP 429 / connection jitter so online stays fast
            kotlinx.coroutines.delay(150L)
            executePostGtxTranslate(targetCode, cleanText)
                ?: executeGetTranslate(
                    url = buildOfficialWebTranslateUrl(targetCode, cleanText),
                    parser = ::parseClients5TranslateJson
                )
        }
    }

    internal suspend fun detectSourceLanguageCode(text: String, fallbackTargetCode: String): String {
        identifyLanguageFn?.let { fn ->
            val custom = fn(text)
            TranslateLanguage.fromLanguageTag(custom)?.let { return it }
        }

        // Fast unambiguous Unicode script detection avoids loading native LanguageIdentification unnecessarily
        detectUnambiguousScriptCode(text)?.let { return it }

        val identifier = if (usesDefaultLanguageIdFactory) {
            getOrCreateSharedLanguageIdentifier()
        } else {
            instanceLanguageIdentifier
        }
        val detectedTag = runCatching {
            identifier.identifyLanguage(text).await()
        }.getOrNull()

        if (!detectedTag.isNullOrBlank() && detectedTag != "und") {
            val mlKitCode = TranslateLanguage.fromLanguageTag(detectedTag)
            if (mlKitCode != null) {
                return mlKitCode
            }
        }

        // Script fallbacks if short text returns "und" on device
        if (text.any { it in '\u0900'..'\u097F' }) return TranslateLanguage.HINDI
        if (text.any { it in '\u0980'..'\u09FF' }) return TranslateLanguage.BENGALI
        if (text.any { it in '\u0600'..'\u06FF' }) return TranslateLanguage.URDU
        if (text.any { it in '\u0B80'..'\u0BFF' }) return TranslateLanguage.TAMIL
        if (text.any { it in '\u0C00'..'\u0C7F' }) return TranslateLanguage.TELUGU
        if (text.any { it in '\u0A80'..'\u0AFF' }) return TranslateLanguage.GUJARATI
        if (text.any { it in '\uAC00'..'\uD7AF' }) return TranslateLanguage.KOREAN
        if (text.any { it in '\u3040'..'\u30FF' }) return TranslateLanguage.JAPANESE
        if (text.any { it in '\u4E00'..'\u9FFF' }) return TranslateLanguage.CHINESE
        if (text.any { it in '\u0400'..'\u04FF' }) return TranslateLanguage.RUSSIAN

        return if (fallbackTargetCode == TranslateLanguage.ENGLISH) {
            TranslateLanguage.HINDI
        } else {
            TranslateLanguage.ENGLISH
        }
    }

    /**
     * Checks if Online Google Translate should be used for [context].
     * Respects [testInternetAvailableOverride] first; when an online test lambda [onlineTranslateFn] is
     * injected without an explicit offline override, uses online mode; otherwise checks live device internet.
     */
    internal fun shouldUseOnlineEngine(context: Context): Boolean {
        testInternetAvailableOverride?.let { return it }
        if (onlineTranslateFn != null) return true
        return isInternetAvailable(context)
    }

    /**
     * Auto-selects Online Google Translate (clients5.google.com) whenever internet is active,
     * falling back to on-device Offline ML Kit ONLY when internet is OFF or online fails.
     * Supports emails and mixed Latin+Devanagari strings without skipping or clipping.
     */
    suspend fun translateOnlineOrOffline(
        context: Context,
        text: String,
        onModelDownloading: () -> Unit = {}
    ): AutoTranslateOutcome? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val targetCode = resolveTargetLanguage(clean)
        if (!hasTranslatableLetters(clean)) {
            return AutoTranslateOutcome(
                result = TranslationResult(
                    originalText = clean,
                    translatedText = clean,
                    sourceLanguageTag = targetCode,
                    targetLanguageTag = targetCode
                ),
                usedOnline = true
            )
        }
        if (shouldUseOnlineEngine(context)) {
            val onlinePair = runCatching {
                performOnlineRequest(targetCode, clean)
            }.getOrNull()
            if (onlinePair != null && onlinePair.first.isNotBlank()) {
                return AutoTranslateOutcome(
                    result = TranslationResult(
                        originalText = clean,
                        translatedText = onlinePair.first.trim(),
                        sourceLanguageTag = onlinePair.second.ifBlank { "auto" },
                        targetLanguageTag = targetCode
                    ),
                    usedOnline = true
                )
            }
        }

        val targetName = if (targetCode == "en") "English" else "Hindi"
        val offlineRes = runCatching {
            translateTextDetailed(
                text = clean,
                targetLanguageName = targetName,
                autoFlipIfSameAsTarget = false,
                preferOnline = false,
                onModelDownloading = onModelDownloading
            )
        }.getOrNull() ?: return null
        return AutoTranslateOutcome(result = offlineRes, usedOnline = false)
    }

    /**
     * Merges OCR lines inside a cropped image region into complete, natural sentences and translates
     * them together as unified context (Online when connected; Offline ML Kit fallback when OFF).
     */
    suspend fun translateUnifiedRegion(
        context: Context,
        rawNodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        onModelDownloading: () -> Unit = {}
    ): UnifiedRegionTranslation? {
        val mergedNodes = mergeNodesIntoCompleteSentences(rawNodes)
        if (mergedNodes.isEmpty()) return null

        val joinedSource = mergedNodes.joinToString("\n") { it.text.trim() }
        val useOnline = shouldUseOnlineEngine(context)
        if (!hasTranslatableLetters(joinedSource)) {
            val targetCode = resolveTargetLanguage(joinedSource)
            val passThrough = mergedNodes.map { node ->
                val clean = node.text.trim()
                TranslatedNode(node, TranslationResult(clean, clean, targetCode, targetCode))
            }
            return UnifiedRegionTranslation(
                nodes = passThrough,
                combinedTranslatedText = joinedSource.trim(),
                targetLanguageTag = targetCode,
                usedOnline = useOnline
            )
        }

        if (useOnline) {
            val onlineBatch = translateLinesBatchOnlineOnly(mergedNodes)
            if (onlineBatch.isNotEmpty()) {
                val combined = onlineBatch.joinToString("\n\n") { it.result.translatedText.trim() }.trim()
                val targetTag = onlineBatch.firstOrNull()?.result?.targetLanguageTag ?: "hi"
                if (combined.isNotEmpty()) {
                    return UnifiedRegionTranslation(
                        nodes = onlineBatch,
                        combinedTranslatedText = combined,
                        targetLanguageTag = targetTag,
                        usedOnline = true
                    )
                }
            }
        }

        val targetCode = resolveTargetLanguage(joinedSource)
        val targetName = if (targetCode == "en") "English" else "Hindi"
        val offlineNodes = mergedNodes.map { node ->
            val clean = node.text.trim()
            val res = runCatching {
                translateTextDetailed(
                    text = clean,
                    targetLanguageName = targetName,
                    autoFlipIfSameAsTarget = false,
                    preferOnline = false,
                    onModelDownloading = onModelDownloading
                )
            }.getOrElse {
                TranslationResult(clean, clean, "auto", targetCode)
            }
            TranslatedNode(node = node, result = res)
        }
        val combined = offlineNodes.joinToString("\n\n") { it.result.translatedText.trim() }.trim()
        return UnifiedRegionTranslation(
            nodes = offlineNodes,
            combinedTranslatedText = combined,
            targetLanguageTag = targetCode,
            usedOnline = false
        )
    }

    /**
     * Online-only single-text translation via translate.googleapis.com/translate_a/single.
     * Never invokes ML Kit offline Translation.getClient(...).
     */
    suspend fun translateOnlineOnly(text: String): TranslationResult? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val targetCode = resolveTargetLanguage(clean)
        if (!hasTranslatableLetters(clean)) {
            return TranslationResult(clean, clean, targetCode, targetCode)
        }
        val onlinePair = runCatching {
            performOnlineRequest(targetCode, clean)
        }.getOrNull() ?: return null
        return TranslationResult(
            originalText = clean,
            translatedText = onlinePair.first.trim(),
            sourceLanguageTag = onlinePair.second.ifBlank { "auto" },
            targetLanguageTag = targetCode
        )
    }

    /**
     * Online-only batch translation for OCR lines inside a cropped image region.
     * Joins all lines with '\n' into ONE single HTTP GET request on Dispatchers.IO and maps
     * translated segments back 1:1 to each node's boundingBox. Never invokes ML Kit Translation.getClient(...).
     */
    suspend fun translateLinesBatchOnlineOnly(
        nodes: List<SmartDotAccessibilityService.ScreenTextNode>
    ): List<TranslatedNode> {
        val validNodes = nodes.mapNotNull { node ->
            val clean = node.text.replace('\n', ' ').trim()
            if (clean.isEmpty()) null else node to clean
        }
        if (validNodes.isEmpty()) return emptyList()

        val joinedSource = validNodes.joinToString("\n") { it.second }
        val targetCode = resolveTargetLanguage(joinedSource)
        val onlinePair = runCatching {
            performOnlineRequest(targetCode, joinedSource)
        }.getOrNull() ?: return emptyList()

        val rawTranslated = onlinePair.first
        val detectedSrc = onlinePair.second.ifBlank { "auto" }
        val splitTranslated = rawTranslated.split('\n')

        val mappedTexts: List<String> = when {
            validNodes.size == 1 -> listOf(rawTranslated.trim())
            splitTranslated.size >= validNodes.size -> {
                validNodes.indices.map { i ->
                    if (i < validNodes.lastIndex) {
                        splitTranslated[i].trim()
                    } else {
                        splitTranslated.subList(i, splitTranslated.size).joinToString(" ").trim()
                    }
                }
            }
            else -> {
                val words = rawTranslated.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (words.isEmpty()) {
                    validNodes.map { it.second }
                } else {
                    val totalChars = validNodes.sumOf { it.second.length }.coerceAtLeast(1)
                    var wordCursor = 0
                    validNodes.mapIndexed { i, (_, src) ->
                        if (i == validNodes.lastIndex) {
                            if (wordCursor < words.size) {
                                words.subList(wordCursor, words.size).joinToString(" ")
                            } else {
                                ""
                            }
                        } else {
                            val share = ((src.length.toFloat() / totalChars.toFloat()) * words.size)
                                .roundToInt()
                                .coerceAtLeast(1)
                            val end = (wordCursor + share).coerceAtMost(words.size)
                            val chunk = if (wordCursor < end) {
                                words.subList(wordCursor, end).joinToString(" ")
                            } else {
                                ""
                            }
                            wordCursor = end
                            chunk
                        }
                    }
                }
            }
        }

        return validNodes.mapIndexed { idx, (node, originalLine) ->
            val translatedLine = mappedTexts.getOrNull(idx)?.trim().orEmpty().ifEmpty { originalLine }
            TranslatedNode(
                node = node,
                result = TranslationResult(
                    originalText = originalLine,
                    translatedText = translatedLine,
                    sourceLanguageTag = detectedSrc,
                    targetLanguageTag = targetCode
                )
            )
        }
    }

    private suspend fun translateWithClient(
        sourceCode: String,
        targetCode: String,
        text: String,
        onModelDownloading: () -> Unit
    ): String {
        translateBlockFn?.let { fn ->
            return fn(sourceCode, targetCode, text, onModelDownloading)
        }

        val pairKey = "$sourceCode->$targetCode"
        val activeTranslators = if (usesDefaultTranslatorFactory) sharedTranslators else instanceTranslators
        val activeDownloaded = if (usesDefaultTranslatorFactory) sharedDownloadedPairs else instanceDownloadedPairs
        val translator = activeTranslators.getOrPut(pairKey) {
            translatorFactory(sourceCode, targetCode)
        }

        if (!activeDownloaded.contains(pairKey)) {
            onModelDownloading()
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions).await()
            activeDownloaded.add(pairKey)
        }

        return translator.translate(text).await()
    }

    fun close() {
        if (!usesDefaultLanguageIdFactory) {
            runCatching { instanceLanguageIdentifier.close() }
        }
        if (!usesDefaultTranslatorFactory) {
            for (translator in instanceTranslators.values) {
                runCatching { translator.close() }
            }
            instanceTranslators.clear()
            instanceDownloadedPairs.clear()
        }
    }

    companion object {
        private val DEFAULT_LANGUAGE_ID_FACTORY: () -> LanguageIdentifier = {
            LanguageIdentification.getClient()
        }
        private val DEFAULT_TRANSLATOR_FACTORY: (sourceCode: String, targetCode: String) -> Translator = { src, dst ->
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(dst)
                .build()
            Translation.getClient(options)
        }
        private val sharedTranslators = ConcurrentHashMap<String, Translator>()
        private val sharedDownloadedPairs = ConcurrentHashMap.newKeySet<String>()
        @Volatile
        private var sharedLanguageIdentifier: LanguageIdentifier? = null

        private fun getOrCreateSharedLanguageIdentifier(): LanguageIdentifier {
            return sharedLanguageIdentifier ?: synchronized(this) {
                sharedLanguageIdentifier ?: DEFAULT_LANGUAGE_ID_FACTORY().also {
                    sharedLanguageIdentifier = it
                }
            }
        }

        fun closeShared() {
            synchronized(this) {
                runCatching { sharedLanguageIdentifier?.close() }
                sharedLanguageIdentifier = null
                for (translator in sharedTranslators.values) {
                    runCatching { translator.close() }
                }
                sharedTranslators.clear()
                sharedDownloadedPairs.clear()
            }
        }

        fun hasTranslatableLetters(text: String): Boolean = text.any { it.isLetter() }

        private fun detectUnambiguousScriptCode(text: String): String? {
            return when {
                text.any { it in '\u0900'..'\u097F' } -> TranslateLanguage.HINDI
                text.any { it in '\u0980'..'\u09FF' } -> TranslateLanguage.BENGALI
                text.any { it in '\u0B80'..'\u0BFF' } -> TranslateLanguage.TAMIL
                text.any { it in '\u0C00'..'\u0C7F' } -> TranslateLanguage.TELUGU
                text.any { it in '\u0A80'..'\u0AFF' } -> TranslateLanguage.GUJARATI
                text.any { it in '\uAC00'..'\uD7AF' } -> TranslateLanguage.KOREAN
                text.any { it in '\u3040'..'\u30FF' } -> TranslateLanguage.JAPANESE
                text.any { it in '\u4E00'..'\u9FFF' } -> TranslateLanguage.CHINESE
                text.any { it in '\u0400'..'\u04FF' } -> TranslateLanguage.RUSSIAN
                else -> null
            }
        }

        val SUPPORTED_LANGUAGES = listOf(
            "Hindi",
            "English",
            "Spanish",
            "Urdu",
            "Bengali",
            "Marathi",
            "Tamil",
            "Telugu",
            "Gujarati",
            "Arabic",
            "French",
            "German",
            "Portuguese",
            "Japanese",
            "Chinese",
            "Korean",
            "Italian",
            "Russian"
        )

        private const val CHROME_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private const val GTX_POST_BASE_URL =
            "https://translate.googleapis.com/translate_a/single"

        fun buildOfficialWebTranslateUrl(targetCode: String, text: String): String {
            val encoded = URLEncoder.encode(text, "UTF-8")
            return "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=$targetCode&q=$encoded"
        }

        fun buildGtxTranslateUrl(targetCode: String, text: String): String {
            val encoded = URLEncoder.encode(text, "UTF-8")
            return "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetCode&dt=t&q=$encoded"
        }

        fun buildWebappFallbackTranslateUrl(targetCode: String, text: String): String {
            val encoded = URLEncoder.encode(text, "UTF-8")
            return "https://translate.googleapis.com/translate_a/single?client=webapp&sl=auto&tl=$targetCode&dt=t&q=$encoded"
        }

        @VisibleForTesting
        internal var testInternetAvailableOverride: Boolean? = null

        fun isInternetAvailable(context: Context): Boolean {
            testInternetAvailableOverride?.let { return it }
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        }

        /**
         * Merges broken OCR lines / horizontal line fragments within the same paragraph into
         * complete, natural unbroken sentences so Google Translate translates full context accurately.
         */
        fun mergeNodesIntoCompleteSentences(
            nodes: List<SmartDotAccessibilityService.ScreenTextNode>
        ): List<SmartDotAccessibilityService.ScreenTextNode> {
            val valid = nodes.mapNotNull { node ->
                val clean = node.text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                if (clean.isEmpty()) null else node.copy(text = clean)
            }
            if (valid.size <= 1) return valid

            val sorted = valid.sortedWith { a, b ->
                val rowDiff = a.boundsInScreen.top - b.boundsInScreen.top
                if (abs(rowDiff) > 14) rowDiff else a.boundsInScreen.left - b.boundsInScreen.left
            }

            // Pass 1: Merge horizontal fragments lying on the same visual line
            val rowMerged = ArrayList<SmartDotAccessibilityService.ScreenTextNode>(sorted.size)
            for (node in sorted) {
                val prev = rowMerged.lastOrNull()
                if (prev != null) {
                    val prevR = prev.boundsInScreen
                    val curR = node.boundsInScreen
                    val minH = minOf(prevR.height(), curR.height()).coerceAtLeast(8).toFloat()
                    val avgH = ((prevR.height().coerceAtLeast(8) + curR.height().coerceAtLeast(8)) * 0.5f)
                    val vertOverlap = (minOf(prevR.bottom, curR.bottom) - maxOf(prevR.top, curR.top)).toFloat()
                    val horizGap = curR.left - prevR.right
                    val sameRow = (vertOverlap / minH) >= 0.45f && horizGap >= -minH && horizGap <= avgH * 2.2f
                    if (sameRow) {
                        val union = Rect(prevR).apply { union(curR) }
                        rowMerged[rowMerged.lastIndex] = prev.copy(
                            text = "${prev.text} ${node.text}".replace(Regex("\\s+"), " ").trim(),
                            boundsInScreen = union
                        )
                        continue
                    }
                }
                rowMerged.add(node)
            }

            if (rowMerged.size <= 1) return rowMerged

            // Pass 2: Merge wrapped vertical lines belonging to the same sentence / paragraph
            val out = ArrayList<SmartDotAccessibilityService.ScreenTextNode>()
            var curText = rowMerged[0].text
            var curRect = Rect(rowMerged[0].boundsInScreen)
            var lastLineRect = rowMerged[0].boundsInScreen

            for (i in 1 until rowMerged.size) {
                val next = rowMerged[i]
                val nextRect = next.boundsInScreen
                val avgLineH = ((lastLineRect.height().coerceAtLeast(12) + nextRect.height().coerceAtLeast(12)) * 0.5f)
                val verticalGap = nextRect.top - lastLineRect.bottom
                val horizontalOverlap = minOf(curRect.right, nextRect.right) - maxOf(curRect.left, nextRect.left)
                val alignedColumn = horizontalOverlap > 0 ||
                    abs(nextRect.left - curRect.left) <= avgLineH * 2.8f ||
                    abs(nextRect.centerX() - curRect.centerX()) <= avgLineH * 3.2f
                val endsTerminal = curText.isNotEmpty() && curText.last() in charArrayOf('.', '!', '?', '।', ':', ';')
                val allowedGap = if (!endsTerminal && horizontalOverlap > 0) {
                    maxOf(avgLineH * 1.05f, 22f)
                } else {
                    maxOf(avgLineH * 0.85f, 18f)
                }
                val shouldMerge = verticalGap >= -(avgLineH * 0.45f) &&
                    verticalGap <= allowedGap &&
                    alignedColumn

                if (shouldMerge) {
                    curText = "$curText ${next.text}".replace(Regex("\\s+"), " ").trim()
                    curRect.union(nextRect)
                    lastLineRect = nextRect
                } else {
                    out.add(
                        SmartDotAccessibilityService.ScreenTextNode(
                            id = out.size,
                            text = curText,
                            boundsInScreen = Rect(curRect),
                            hasVisibleText = true
                        )
                    )
                    curText = next.text
                    curRect = Rect(nextRect)
                    lastLineRect = nextRect
                }
            }
            out.add(
                SmartDotAccessibilityService.ScreenTextNode(
                    id = out.size,
                    text = curText,
                    boundsInScreen = Rect(curRect),
                    hasVisibleText = true
                )
            )
            return out
        }

        /**
         * Smart bi-directional auto-language detection:
         * - Counts Devanagari characters (\u0900..\u097F) vs total alphabetic letters (including Latin emails/URLs).
         * - Returns "en" ONLY when Devanagari makes up >= 40% of alphabetic characters.
         * - Otherwise (emails like ssksuraj2003@gmail.com, English, or other scripts) returns "hi" (Hindi).
         */
        fun resolveTargetLanguage(text: String): String {
            var devanagariCount = 0
            var letterCount = 0
            for (ch in text) {
                if (ch in '\u0900'..'\u097F') {
                    devanagariCount++
                    letterCount++
                } else if (ch.isLetter()) {
                    letterCount++
                }
            }
            if (letterCount == 0 || devanagariCount == 0) return "hi"
            val devanagariRatio = devanagariCount.toFloat() / letterCount.toFloat()
            return if (devanagariRatio >= 0.40f) "en" else "hi"
        }

        fun parseClients5TranslateJson(jsonBody: String): Pair<String, String>? {
            val trimmed = jsonBody.trim()
            if (trimmed.isEmpty()) return null

            if (trimmed.startsWith("{")) {
                val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
                val sentences = obj.optJSONArray("sentences") ?: return null
                val sb = StringBuilder()
                for (i in 0 until sentences.length()) {
                    val item = sentences.optJSONObject(i) ?: continue
                    sb.append(item.optString("trans", ""))
                }
                val translated = sb.toString().trim()
                if (translated.isEmpty()) return null
                val detectedSrc = obj.optString("src", "auto").ifBlank { "auto" }
                return translated to detectedSrc
            }

            if (trimmed.startsWith("[")) {
                val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
                if (arr.length() == 0) return null
                val first = arr.opt(0)

                if (first is String) {
                    val translated = first.trim()
                    if (translated.isEmpty()) return null
                    val detectedSrc = (arr.opt(1) as? String)?.takeIf { it.isNotBlank() } ?: "auto"
                    return translated to detectedSrc
                }

                if (first is JSONArray) {
                    if (first.length() > 0 && first.opt(0) is JSONArray) {
                        return parseGoogleFreeTranslateJson(trimmed)
                    }
                    val sb = StringBuilder()
                    var detectedSrc = "auto"
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONArray(i) ?: continue
                        sb.append(item.optString(0, ""))
                        if (detectedSrc == "auto") {
                            val lang = item.optString(1, "").trim()
                            if (lang.isNotEmpty() && lang.length <= 12) {
                                detectedSrc = lang
                            }
                        }
                    }
                    val translated = sb.toString().trim()
                    if (translated.isEmpty()) return null
                    return translated to detectedSrc
                }
            }

            if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                val decoded = runCatching { JSONArray("[$trimmed]").optString(0, "").trim() }.getOrNull()
                if (!decoded.isNullOrEmpty()) return decoded to "auto"
            }

            return null
        }

        fun parseGoogleFreeTranslateJson(jsonBody: String): Pair<String, String>? {
            val root = JSONArray(jsonBody)
            val sentences = root.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until sentences.length()) {
                val seg = sentences.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                sb.append(piece)
            }
            val translated = sb.toString().trim()
            if (translated.isEmpty()) return null
            val detectedLang = root.optString(2, "auto")
            return translated to detectedLang
        }

        fun resolveTargetLanguageCode(languageName: String): String {
            return when (languageName.trim().lowercase()) {
                "english", "en" -> TranslateLanguage.ENGLISH
                "hindi", "hi" -> TranslateLanguage.HINDI
                "spanish", "es" -> TranslateLanguage.SPANISH
                "urdu", "ur" -> TranslateLanguage.URDU
                "bengali", "bn" -> TranslateLanguage.BENGALI
                "marathi", "mr" -> TranslateLanguage.MARATHI
                "tamil", "ta" -> TranslateLanguage.TAMIL
                "telugu", "te" -> TranslateLanguage.TELUGU
                "gujarati", "gu" -> TranslateLanguage.GUJARATI
                "arabic", "ar" -> TranslateLanguage.ARABIC
                "french", "fr" -> TranslateLanguage.FRENCH
                "german", "de" -> TranslateLanguage.GERMAN
                "portuguese", "pt" -> TranslateLanguage.PORTUGUESE
                "japanese", "ja" -> TranslateLanguage.JAPANESE
                "chinese", "zh" -> TranslateLanguage.CHINESE
                "korean", "ko" -> TranslateLanguage.KOREAN
                "italian", "it" -> TranslateLanguage.ITALIAN
                "russian", "ru" -> TranslateLanguage.RUSSIAN
                else -> TranslateLanguage.fromLanguageTag(languageName.trim()) ?: TranslateLanguage.HINDI
            }
        }
    }
}
