// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

import android.util.Log
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.LineLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * ML Kit's Language ID, on the device and with its model in the APK: which languages a line could be in.
 * Asked only for "Every line", before a line is sent to be translated by itself ([LineLanguage]).
 */
class LineLanguageId {
    private val client by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(LineLanguage.ENOUGH).build())
    }

    /** [text] is in another language than [learning], as far as Language ID can tell; false when it cannot. */
    suspend fun elsewhere(text: String, learning: Language): Boolean {
        if (LineLanguage.tags(learning) == null) return false
        val guesses: List<Pair<String, Float>> = try {
            suspendCancellableCoroutine<List<Pair<String, Float>>> { waiting ->
                client.identifyPossibleLanguages(text)
                    .addOnSuccessListener { found -> waiting.resume(found.map { it.languageTag to it.confidence }.sortedByDescending { it.second }) }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "Language ID failed", e)
                        waiting.resume(emptyList())
                    }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Language ID failed", e)
            emptyList()
        }
        return LineLanguage.elsewhere(text, learning, guesses).also { if (it) Log.i(TAG, "not translated by itself, read as ${guesses.firstOrNull()?.first}: $text") }
    }

    private companion object {
        const val TAG = "LfgLanguageId"
    }
}
