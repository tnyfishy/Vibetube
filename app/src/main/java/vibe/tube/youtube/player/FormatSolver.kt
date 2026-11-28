package vibe.tube.youtube.player

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import vibe.tube.youtube.cipher.CipherDeobfuscator
import vibe.tube.youtube.cipher.PipePipeNsigDecoder

/**
 * Turns a /player answer whose formats are signed (`signatureCipher`) or carry a throttling `n`
 * into one with plain, playable URLs, so [StreamResolver.parse] stays a pure reader. Formats whose
 * signature cannot be solved are left as they came and counted as cipher-skipped by the parser.
 */
object FormatSolver {
    private val N_PARAM = Regex("[?&]n=")

    suspend fun solve(root: JsonObject, preferRemote: Boolean = false): JsonObject {
        val streaming = root["streamingData"] as? JsonObject ?: return root
        val formats = streaming.list("formats")
        val adaptive = streaming.list("adaptiveFormats")
        val ciphers = (formats + adaptive).mapNotNull { f ->
            (f as? JsonObject)?.let { SignatureCipher.parse(it.text("signatureCipher") ?: it.text("cipher")) }
        }
        val solved = if (ciphers.isEmpty()) emptyMap() else solveSignatures(ciphers.map { it.signature }, preferRemote)
        val signedFormats = formats.map { signed(it, solved) }
        val signedAdaptive = adaptive.map { signed(it, solved) }
        val sampleUrlsByN = LinkedHashMap<String, String>()
        for (item in signedFormats + signedAdaptive) {
            val url = (item as? JsonObject)?.text("url") ?: continue
            if (!N_PARAM.containsMatchIn(url)) continue
            val rawN = PipePipeNsigDecoder.rawN(url) ?: continue
            sampleUrlsByN.putIfAbsent(rawN, url)
        }
        val decodedN = if (sampleUrlsByN.isEmpty()) emptyMap() else solveNParams(sampleUrlsByN, preferRemote)
        val finalFormats = signedFormats.map { applyDecodedN(it, decodedN) }
        val finalAdaptive = signedAdaptive.map { applyDecodedN(it, decodedN) }
        val rebuilt = JsonObject(streaming + mapOf("formats" to JsonArray(finalFormats), "adaptiveFormats" to JsonArray(finalAdaptive)))
        return JsonObject(root + ("streamingData" to rebuilt))
    }

    private suspend fun solveSignatures(signatures: List<String>, preferRemote: Boolean): Map<String, String> {
        val unique = signatures.distinct()
        if (preferRemote) {
            val remote = PipePipeNsigDecoder.decodeSignatures(unique)
            if (remote.keys.containsAll(unique)) return remote
            val local = CipherDeobfuscator.deobfuscateSignatures(unique.filter { it !in remote })
            return remote + local
        }
        val local = CipherDeobfuscator.deobfuscateSignatures(unique)
        if (local.keys.containsAll(unique)) return local
        val remote = PipePipeNsigDecoder.decodeSignatures(unique.filter { it !in local })
        return local + remote
    }

    private suspend fun solveNParams(sampleUrlsByN: Map<String, String>, preferRemote: Boolean): Map<String, String> {
        val decoded = HashMap<String, String>(sampleUrlsByN.size)
        if (preferRemote) {
            PipePipeNsigDecoder.prefetch(sampleUrlsByN.values.toList())
            for ((rawN, sampleUrl) in sampleUrlsByN) {
                val fixed = PipePipeNsigDecoder.deobfuscateUrl(sampleUrl)
                    ?: CipherDeobfuscator.transformNParamInUrl(sampleUrl).takeIf { it != sampleUrl }
                    ?: continue
                val transformed = PipePipeNsigDecoder.rawN(fixed)?.takeIf { it != rawN } ?: continue
                decoded[rawN] = transformed
            }
            return decoded
        }
        val unresolved = LinkedHashMap<String, String>()
        for ((rawN, sampleUrl) in sampleUrlsByN) {
            val fixed = CipherDeobfuscator.transformNParamInUrl(sampleUrl).takeIf { it != sampleUrl }
            val transformed = fixed?.let { PipePipeNsigDecoder.rawN(it) }?.takeIf { it != rawN }
            if (transformed != null) decoded[rawN] = transformed else unresolved[rawN] = sampleUrl
        }
        if (unresolved.isNotEmpty()) {
            PipePipeNsigDecoder.prefetch(unresolved.values.toList())
            for ((rawN, sampleUrl) in unresolved) {
                val fixed = PipePipeNsigDecoder.deobfuscateUrl(sampleUrl) ?: continue
                val transformed = PipePipeNsigDecoder.rawN(fixed)?.takeIf { it != rawN } ?: continue
                decoded[rawN] = transformed
            }
        }
        return decoded
    }

    private fun signed(format: JsonElement, solved: Map<String, String>): JsonElement {
        val obj = format as? JsonObject ?: return format
        if (obj.text("url") != null) return obj
        val cipher = SignatureCipher.parse(obj.text("signatureCipher") ?: obj.text("cipher")) ?: return obj
        val solvedSignature = solved[cipher.signature] ?: return obj
        return JsonObject(obj + ("url" to JsonPrimitive(cipher.signedUrl(solvedSignature))))
    }

    private fun applyDecodedN(format: JsonElement, decodedN: Map<String, String>): JsonElement {
        if (decodedN.isEmpty()) return format
        val obj = format as? JsonObject ?: return format
        val url = obj.text("url") ?: return format
        val rawN = PipePipeNsigDecoder.rawN(url) ?: return format
        val transformed = decodedN[rawN] ?: return format
        return JsonObject(obj + ("url" to JsonPrimitive(PipePipeNsigDecoder.replaceNParam(url, transformed))))
    }

    private fun JsonObject.list(key: String): List<JsonElement> = (get(key) as? JsonArray)?.toList().orEmpty()

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
