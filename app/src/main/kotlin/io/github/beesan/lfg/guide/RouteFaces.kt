// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.beesan.lfg.names.CastMember
import io.github.beesan.lfg.names.NameReadingsParser
import java.io.File

/**
 * Whose route a route is, from its title and the visual novel's cast, and that
 * character's face, kept small beside the guides (`faces/<vn>/<id>.png`) for the
 * routes wheel. A route gets a face only when its title names one character: a
 * common route, an ending or a route of two keeps its flag.
 */
class RouteFaces(private val dir: File) {
    /** The face kept for [member] of visual novel [vnId], or null when none is kept yet. */
    fun kept(vnId: String, member: CastMember): File? = file(vnId, member)?.takeIf { it.isFile && it.length() > 0 }

    /** Keeps [member]'s face from the picture [bytes]: the top of it, made square, where a portrait's face is. */
    fun keep(vnId: String, member: CastMember, bytes: ByteArray): File? = file(vnId, member)?.let { keep(it, bytes) }

    private fun keep(out: File, bytes: ByteArray): File? {
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        try {
            val side = minOf(picture.width, picture.height)
            val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, 0, side, side)
            val small = Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
            out.parentFile?.mkdirs()
            val part = File(out.path + ".part")
            part.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (small !== square) small.recycle()
            if (square !== picture) square.recycle()
            return out.takeIf { part.renameTo(it) }
        } finally {
            picture.recycle()
        }
    }

    /** The face kept for a route's VN-Guide [portrait] in guide [slug], or null. */
    fun kept(slug: String, portrait: String): File? = portraitFile(slug, portrait)?.takeIf { it.isFile && it.length() > 0 }

    /** Keeps the face from a route's VN-Guide [portrait]. */
    fun keep(slug: String, portrait: String, bytes: ByteArray): File? = portraitFile(slug, portrait)?.let { keep(it, bytes) }

    private fun portraitFile(slug: String, portrait: String): File? {
        if (!GuideFormat.safeId(slug) || !GuideFormat.portraitUrl.matches(portrait)) return null
        return File(File(dir, "guide"), "$slug/${GuideFormat.portraitFile(portrait).substringBeforeLast('.')}.png")
    }

    private fun file(vnId: String, member: CastMember): File? {
        if (!GuideFormat.safeId(vnId) || !GuideFormat.safeId(member.id)) return null
        return File(File(dir, vnId), "${member.id}.png")
    }

    companion object {
        /** How many pixels a side a face is kept at: a wheel's slice draws it far smaller. */
        const val SIZE = 128

        private val word = Regex("[\\p{L}\\p{N}]+")

        /** What a route's title says around the name: ルート, END, which ending and the like, and marks. */
        private val routeWords = Regex("ルート|√|エンド|END|編|トゥルー|グッド|バッド|ハッピー|ノーマル|エピローグ|[\\p{P}\\p{S}\\s]", RegexOption.IGNORE_CASE)

        /** A part in brackets: （トゥルーエンド）, 【任意】, (Good End). */
        private val bracketed = Regex("[（(【\\[［〔][^）)】\\]］〕]*[）)】\\]］〕]")

        private fun bareName(text: String, cast: List<CastMember>): CastMember? {
            val bare = text.replace(routeWords, "")
            if (bare.isEmpty()) return null
            return cast.filter { member ->
                val parts = NameReadingsParser.splitJapaneseName(member.written)
                bare in listOfNotNull(parts.given, parts.family, parts.combined, member.written.replace(" ", ""))
            }.distinctBy { it.written }.singleOrNull()
        }

        /**
         * The one character of [cast] the route [title] is named for, or null: none, or more than
         * one (a route of two heroines, or a family name two of them share).
         */
        fun whose(title: String, cast: List<CastMember>): CastMember? {
            // The name with what is in brackets left out (伊吹 風子（トゥルーエンド）, 【任意】春原陽平バッドエンド),
            // else a name in the brackets alone (AFTER STORY（古河 秋生）).
            bareName(title.replace(bracketed, ""), cast)?.let { return it }
            bracketed.findAll(title).firstNotNullOfOrNull { bareName(it.value, cast) }?.let { return it }
            val words = word.findAll(title.lowercase()).map { it.value }.toSet()
            // A title that is a name and nothing more: a given name of one character (澪ルート) counts too.
            val bare = title.replace(routeWords, "")
            val named = cast.filter { member ->
                val parts = NameReadingsParser.splitJapaneseName(member.written)
                bare.isNotEmpty() && bare in listOfNotNull(parts.given, parts.family, parts.combined, member.written.replace(" ", "")) ||
                    member.spellings.any { it in title } ||
                    // A title in letters: one of the romanised name's words, whole.
                    member.romanised.lowercase().split(' ', '-').any { it.length >= 3 && it in words }
            }
            return named.distinctBy { it.written }.singleOrNull()
        }
    }
}
