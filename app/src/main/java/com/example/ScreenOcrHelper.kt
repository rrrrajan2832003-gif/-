package com.example

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 100% free on-device ML Kit OCR (Latin + Devanagari) for in-memory screen Bitmaps.
 * Extracts individual word elements (`Text.Element`) and lines (`Text.Line`) with exact
 * screen-pixel Rect coordinates so text inside photos, images, videos, and apps is aligned 1:1.
 */
class ScreenOcrHelper(
    private val latinRecognizerFactory: () -> TextRecognizer = { getOrInitWarmLatinRecognizer() },
    private val devanagariRecognizerFactory: () -> TextRecognizer = { getOrInitWarmDevanagariRecognizer() },
    private val customOcrRunner: (suspend (Bitmap) -> Pair<List<OcrRawItem>, List<OcrRawItem>>)? = null
) {

    data class OcrRawItem(
        val text: String,
        val rect: Rect,
        val isLine: Boolean,
        val isBlock: Boolean = false
    )

    data class OcrScreenResult(
        val wordNodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        val lineNodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        val blockNodes: List<SmartDotAccessibilityService.ScreenTextNode> = emptyList()
    )

    private val latinRecognizer: TextRecognizer by lazy(latinRecognizerFactory)
    private val devanagariRecognizer: TextRecognizer by lazy(devanagariRecognizerFactory)

    suspend fun recognizeInMemoryBitmap(
        bitmap: Bitmap,
        targetScreenWidth: Int,
        targetScreenHeight: Int
    ): OcrScreenResult = withContext(Dispatchers.Default) {
        val bmpW = bitmap.width.coerceAtLeast(1)
        val bmpH = bitmap.height.coerceAtLeast(1)
        val scaleX = if (targetScreenWidth > 0 && targetScreenWidth != bmpW) {
            targetScreenWidth.toFloat() / bmpW.toFloat()
        } else {
            1f
        }
        val scaleY = if (targetScreenHeight > 0 && targetScreenHeight != bmpH) {
            targetScreenHeight.toFloat() / bmpH.toFloat()
        } else {
            1f
        }

        val (latinItems, devanagariItems) = if (customOcrRunner != null) {
            customOcrRunner.invoke(bitmap)
        } else {
            val image = InputImage.fromBitmap(bitmap, 0)
            val latinDeferred = async {
                runCatching { latinRecognizer.process(image).await() }
                    .onFailure { Log.w(TAG, "Latin OCR pass failed", it) }
                    .getOrNull()
                    ?.let(::extractRawItems)
                    ?: emptyList()
            }
            val devanagariDeferred = async {
                runCatching { devanagariRecognizer.process(image).await() }
                    .onFailure { Log.w(TAG, "Devanagari OCR pass failed", it) }
                    .getOrNull()
                    ?.let(::extractRawItems)
                    ?: emptyList()
            }
            latinDeferred.await() to devanagariDeferred.await()
        }

        mergeScaleAndBuildNodes(
            latinItems = latinItems,
            devanagariItems = devanagariItems,
            scaleX = scaleX,
            scaleY = scaleY,
            maxWidth = if (targetScreenWidth > 0) targetScreenWidth else bmpW,
            maxHeight = if (targetScreenHeight > 0) targetScreenHeight else bmpH
        )
    }

    fun close() {
        val warmLatin = warmLatinRecognizer
        val warmDevanagari = warmDevanagariRecognizer
        runCatching {
            if (latinRecognizer !== warmLatin) latinRecognizer.close()
        }
        runCatching {
            if (devanagariRecognizer !== warmDevanagari) devanagariRecognizer.close()
        }
    }

    companion object {
        private const val TAG = "ScreenOcrHelper"
        private const val ROW_SORT_TOLERANCE_PX = 20

        @Volatile
        private var warmLatinRecognizer: TextRecognizer? = null

        @Volatile
        private var warmDevanagariRecognizer: TextRecognizer? = null

        @Volatile
        private var prewarmAttempted: Boolean = false

        @Synchronized
        fun getOrInitWarmLatinRecognizer(): TextRecognizer {
            return warmLatinRecognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                warmLatinRecognizer = it
            }
        }

        @Synchronized
        fun getOrInitWarmDevanagariRecognizer(): TextRecognizer {
            return warmDevanagariRecognizer ?: TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()).also {
                warmDevanagariRecognizer = it
            }
        }

        fun prewarm(context: android.content.Context? = null): TextRecognizer? {
            prewarmAttempted = true
            if (context != null) {
                runCatching {
                    com.google.mlkit.common.sdkinternal.MlKitContext.initializeIfNeeded(context.applicationContext)
                }
            }
            return runCatching {
                getOrInitWarmDevanagariRecognizer()
                getOrInitWarmLatinRecognizer()
            }.getOrNull()
        }

        fun isPrewarmed(): Boolean = warmLatinRecognizer != null || prewarmAttempted

        fun extractRawItems(visionText: Text): List<OcrRawItem> {
            val items = ArrayList<OcrRawItem>()
            for (block in visionText.textBlocks) {
                val blockLineTexts = ArrayList<String>()
                for (line in block.lines) {
                    val lineText = line.text.trim()
                    val lineBox = line.boundingBox
                    if (lineText.isNotEmpty() && lineBox != null && lineBox.width() > 0 && lineBox.height() > 0) {
                        items.add(OcrRawItem(lineText, Rect(lineBox), isLine = true))
                        blockLineTexts.add(lineText)
                    }
                    if (lineText.isEmpty() || lineBox == null || lineBox.width() <= 0 || lineBox.height() <= 0) {
                        continue
                    }
                    val elementPairs = line.elements.mapNotNull { element ->
                        val elemText = element.text.trim()
                        val elemBox = element.boundingBox ?: lineBox
                        if (elemText.isNotEmpty() && elemBox.width() > 0 && elemBox.height() > 0) {
                            elemText to Rect(elemBox)
                        } else {
                            null
                        }
                    }
                    items.addAll(coalesceLineElementsToTokens(lineText, Rect(lineBox), elementPairs))
                }
                val blockBox = block.boundingBox
                val blockText = blockLineTexts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                if (blockText.isNotEmpty() && blockBox != null && blockBox.width() > 0 && blockBox.height() > 0) {
                    items.add(OcrRawItem(blockText, Rect(blockBox), isLine = false, isBlock = true))
                }
            }
            return items
        }

        /**
         * Preserves exact raw `line.text` tokens (including `_`, `.`, `-`, Hindi matras) when ML Kit
         * splits punctuated tokens (like `pp_hnj.`) across multiple `Text.Element`s or omits symbol boxes.
         */
        internal fun coalesceLineElementsToTokens(
            lineText: String,
            lineBox: Rect,
            elementPairs: List<Pair<String, Rect>>
        ): List<OcrRawItem> {
            val rawTokens = coalesceWhitespaceTokens(lineText, lineBox, elementPairs)
            if (rawTokens.isEmpty()) return emptyList()

            val subTokenRegex = Regex("[^_]+")
            val splitOut = ArrayList<OcrRawItem>(rawTokens.size)
            for (item in rawTokens) {
                if (!item.text.contains('_')) {
                    splitOut.add(item)
                    continue
                }
                val matches = subTokenRegex.findAll(item.text).toList()
                if (matches.isEmpty()) continue
                if (matches.size == 1 && matches[0].value == item.text) {
                    splitOut.add(item)
                    continue
                }
                val tokenLen = item.text.length.coerceAtLeast(1)
                val box = item.rect
                val boxW = box.width().coerceAtLeast(1)
                for (m in matches) {
                    val startFrac = m.range.first.toFloat() / tokenLen.toFloat()
                    val endFrac = (m.range.last + 1).toFloat() / tokenLen.toFloat()
                    val subLeft = (box.left + boxW * startFrac).roundToInt()
                        .coerceIn(box.left, (box.right - 1).coerceAtLeast(box.left))
                    val subRight = (box.left + boxW * endFrac).roundToInt()
                        .coerceIn(subLeft + 1, box.right.coerceAtLeast(subLeft + 1))
                    splitOut.add(
                        OcrRawItem(
                            text = m.value,
                            rect = Rect(subLeft, box.top, subRight, box.bottom),
                            isLine = false
                        )
                    )
                }
            }
            return splitOut
        }

        private fun coalesceWhitespaceTokens(
            lineText: String,
            lineBox: Rect,
            elementPairs: List<Pair<String, Rect>>
        ): List<OcrRawItem> {
            val tokens = lineText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return emptyList()
            if (tokens.size == 1) {
                val unionRect = Rect()
                var hasAny = false
                for ((_, rect) in elementPairs) {
                    if (!hasAny) {
                        unionRect.set(rect)
                        hasAny = true
                    } else {
                        unionRect.union(rect)
                    }
                }
                val resolvedRect = if (hasAny && unionRect.width() > 0 && unionRect.height() > 0) {
                    unionRect
                } else {
                    Rect(lineBox)
                }
                return listOf(OcrRawItem(tokens[0], resolvedRect, isLine = false))
            }
            if (elementPairs.size == tokens.size) {
                return tokens.mapIndexed { idx, token ->
                    OcrRawItem(token, Rect(elementPairs[idx].second), isLine = false)
                }
            }
            if (elementPairs.isEmpty()) {
                val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1)
                var curLeft = lineBox.left.toFloat()
                return tokens.mapIndexed { idx, token ->
                    val frac = token.length.toFloat() / totalChars.toFloat()
                    val right = if (idx == tokens.lastIndex) {
                        lineBox.right
                    } else {
                        (curLeft + lineBox.width() * frac).roundToInt()
                            .coerceIn(curLeft.roundToInt() + 1, lineBox.right)
                    }
                    val rect = Rect(curLeft.roundToInt(), lineBox.top, right, lineBox.bottom)
                    curLeft = right.toFloat()
                    OcrRawItem(token, rect, isLine = false)
                }
            }

            val out = ArrayList<OcrRawItem>(tokens.size)
            var elemIdx = 0
            for (tIdx in tokens.indices) {
                val token = tokens[tIdx]
                val remainingTokensAfter = tokens.size - 1 - tIdx
                val matchedRect = Rect()
                var matchedCount = 0
                var cursor = 0

                while (elemIdx < elementPairs.size &&
                    (elementPairs.size - elemIdx) > remainingTokensAfter
                ) {
                    val elemText = elementPairs[elemIdx].first
                    val elemRect = elementPairs[elemIdx].second
                    val foundAt = token.indexOf(elemText, startIndex = cursor)
                    val matchesInsideToken = foundAt >= 0 && (matchedCount == 0 || cursor < token.length)
                    if (matchesInsideToken) {
                        if (matchedCount == 0) {
                            matchedRect.set(elemRect)
                        } else {
                            matchedRect.union(elemRect)
                        }
                        cursor = foundAt + elemText.length
                        matchedCount++
                        elemIdx++
                        if (cursor >= token.length) break
                    } else if (matchedCount == 0 && tIdx == tokens.lastIndex) {
                        // Consume trailing fragments on final token if they don't align cleanly
                        matchedRect.set(elemRect)
                        matchedCount++
                        elemIdx++
                    } else {
                        break
                    }
                }

                val resolved = if (matchedCount > 0 && matchedRect.width() > 0 && matchedRect.height() > 0) {
                    matchedRect
                } else {
                    val prevRight = out.lastOrNull()?.rect?.right ?: lineBox.left
                    val nextLeft = elementPairs.getOrNull(elemIdx)?.second?.left ?: lineBox.right
                    val l = prevRight.coerceIn(lineBox.left, (lineBox.right - 2).coerceAtLeast(lineBox.left))
                    val r = nextLeft.coerceIn(l + 1, lineBox.right.coerceAtLeast(l + 1))
                    Rect(l, lineBox.top, r, lineBox.bottom)
                }
                out.add(OcrRawItem(token, resolved, isLine = false))
            }
            return out
        }

        fun mergeScaleAndBuildNodes(
            latinItems: List<OcrRawItem>,
            devanagariItems: List<OcrRawItem>,
            scaleX: Float = 1f,
            scaleY: Float = 1f,
            maxWidth: Int = Int.MAX_VALUE,
            maxHeight: Int = Int.MAX_VALUE
        ): OcrScreenResult {
            val mergedWords = mergeItemsByScript(
                latinList = latinItems.filter { !it.isLine && !it.isBlock },
                devanagariList = devanagariItems.filter { !it.isLine && !it.isBlock }
            )
            val mergedLines = mergeItemsByScript(
                latinList = latinItems.filter { it.isLine },
                devanagariList = devanagariItems.filter { it.isLine }
            )
            val mergedBlocks = mergeItemsByScript(
                latinList = latinItems.filter { it.isBlock },
                devanagariList = devanagariItems.filter { it.isBlock }
            )

            val scaledWords = scaleAndSortNodes(mergedWords, scaleX, scaleY, maxWidth, maxHeight)
            val scaledLines = scaleAndSortNodes(mergedLines, scaleX, scaleY, maxWidth, maxHeight)
            val scaledBlocks = scaleAndSortNodes(mergedBlocks, scaleX, scaleY, maxWidth, maxHeight)
            return OcrScreenResult(
                wordNodes = scaledWords,
                lineNodes = scaledLines,
                blockNodes = scaledBlocks
            )
        }

        /**
         * Groups adjacent OCR lines from the same paragraph into unified full-context sentence blocks
         * (joining wrapped lines with spaces instead of breaking mid-sentence on newlines).
         */
        fun groupLinesIntoParagraphBlocks(
            lines: List<SmartDotAccessibilityService.ScreenTextNode>
        ): List<SmartDotAccessibilityService.ScreenTextNode> {
            val valid = lines.mapNotNull { node ->
                val clean = node.text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                if (clean.isEmpty()) null else node.copy(text = clean)
            }
            if (valid.size <= 1) return valid

            val sorted = valid.sortedWith { a, b ->
                val rowDiff = a.boundsInScreen.top - b.boundsInScreen.top
                if (abs(rowDiff) > ROW_SORT_TOLERANCE_PX) rowDiff else a.boundsInScreen.left - b.boundsInScreen.left
            }

            val blocks = ArrayList<SmartDotAccessibilityService.ScreenTextNode>()
            var curTexts = ArrayList<String>().apply { add(sorted[0].text) }
            var curRect = Rect(sorted[0].boundsInScreen)
            var lastLineRect = sorted[0].boundsInScreen

            for (i in 1 until sorted.size) {
                val next = sorted[i]
                val nextRect = next.boundsInScreen
                val avgLineH = ((lastLineRect.height().coerceAtLeast(12) + nextRect.height().coerceAtLeast(12)) * 0.5f)
                val verticalGap = nextRect.top - lastLineRect.bottom
                val horizontalOverlap = minOf(curRect.right, nextRect.right) - maxOf(curRect.left, nextRect.left)
                val sameColumn = horizontalOverlap > 0 || abs(nextRect.left - curRect.left) <= avgLineH * 2.5f
                val isSameParagraph = verticalGap >= -(avgLineH * 0.45f) &&
                    verticalGap <= maxOf(avgLineH * 0.85f, 18f) &&
                    sameColumn

                if (isSameParagraph) {
                    curTexts.add(next.text)
                    curRect.union(nextRect)
                    lastLineRect = nextRect
                } else {
                    blocks.add(
                        SmartDotAccessibilityService.ScreenTextNode(
                            id = blocks.size,
                            text = curTexts.joinToString(" ").replace(Regex("\\s+"), " ").trim(),
                            boundsInScreen = Rect(curRect),
                            hasVisibleText = true
                        )
                    )
                    curTexts = ArrayList<String>().apply { add(next.text) }
                    curRect = Rect(nextRect)
                    lastLineRect = nextRect
                }
            }
            blocks.add(
                SmartDotAccessibilityService.ScreenTextNode(
                    id = blocks.size,
                    text = curTexts.joinToString(" ").replace(Regex("\\s+"), " ").trim(),
                    boundsInScreen = Rect(curRect),
                    hasVisibleText = true
                )
            )
            return blocks
        }

        private fun mergeItemsByScript(
            latinList: List<OcrRawItem>,
            devanagariList: List<OcrRawItem>
        ): List<OcrRawItem> {
            val devanagariSpecific = devanagariList.filter { item ->
                item.text.any { it in '\u0900'..'\u097F' }
            }
            val merged = ArrayList<OcrRawItem>(latinList.size + devanagariSpecific.size)

            // Keep Latin items unless a Devanagari-script detection occupies the same bounding box
            for (latin in latinList) {
                val overshadowedByHindi = devanagariSpecific.any { dev ->
                    overlapRatioOfSmaller(latin.rect, dev.rect) >= 0.35f
                }
                if (!overshadowedByHindi) {
                    merged.add(latin)
                }
            }

            // Add all Devanagari-script items, plus non-overlapping items only present in Devanagari pass
            merged.addAll(devanagariSpecific)
            for (devOther in devanagariList) {
                if (devOther.text.any { it in '\u0900'..'\u097F' }) continue
                val alreadyCovered = merged.any { existing ->
                    overlapRatioOfSmaller(existing.rect, devOther.rect) >= 0.35f
                }
                if (!alreadyCovered) {
                    merged.add(devOther)
                }
            }
            return merged
        }

        private fun overlapRatioOfSmaller(a: Rect, b: Rect): Float {
            val interLeft = maxOf(a.left, b.left)
            val interTop = maxOf(a.top, b.top)
            val interRight = minOf(a.right, b.right)
            val interBottom = minOf(a.bottom, b.bottom)
            if (interRight <= interLeft || interBottom <= interTop) return 0f

            val interArea = (interRight - interLeft).toLong() * (interBottom - interTop).toLong()
            val areaA = (a.width().coerceAtLeast(1)).toLong() * (a.height().coerceAtLeast(1)).toLong()
            val areaB = (b.width().coerceAtLeast(1)).toLong() * (b.height().coerceAtLeast(1)).toLong()
            val smallerArea = minOf(areaA, areaB).coerceAtLeast(1L)
            return interArea.toFloat() / smallerArea.toFloat()
        }

        private fun scaleAndSortNodes(
            items: List<OcrRawItem>,
            scaleX: Float,
            scaleY: Float,
            maxWidth: Int,
            maxHeight: Int
        ): List<SmartDotAccessibilityService.ScreenTextNode> {
            val scaled = items.mapNotNull { item ->
                val left = (item.rect.left * scaleX).roundToInt().coerceIn(0, (maxWidth - 1).coerceAtLeast(0))
                val top = (item.rect.top * scaleY).roundToInt().coerceIn(0, (maxHeight - 1).coerceAtLeast(0))
                val right = (item.rect.right * scaleX).roundToInt().coerceIn(left + 1, maxWidth.coerceAtLeast(left + 1))
                val bottom = (item.rect.bottom * scaleY).roundToInt().coerceIn(top + 1, maxHeight.coerceAtLeast(top + 1))
                if (right <= left || bottom <= top) return@mapNotNull null
                item.text to Rect(left, top, right, bottom)
            }.sortedWith { a, b ->
                val rowDiff = a.second.top - b.second.top
                if (abs(rowDiff) > ROW_SORT_TOLERANCE_PX) {
                    rowDiff
                } else {
                    a.second.left - b.second.left
                }
            }

            return scaled.mapIndexed { idx, (text, rect) ->
                SmartDotAccessibilityService.ScreenTextNode(
                    id = idx,
                    text = text,
                    boundsInScreen = rect,
                    hasVisibleText = true
                )
            }
        }
    }
}
