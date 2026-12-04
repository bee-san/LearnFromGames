// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.names.VnMatch
import io.github.beesan.lfg.names.VnResult

/**
 * Rules for the first-time screen shown when a game opens: when to ask,
 * which VNDB match starts selected, and how a chosen match is saved.
 */
object GameWelcome {
    /**
     * Whether LFG should show the first-time screen for [game] right now.
     *
     * Games known before this screen came, with lines kept, are counted as answered
     * by the database's migration 10 to 11 and are not asked. The tutorial ([ownPackage]),
     * ordinary apps, and games already set to Never or On demand are skipped. Steam launchers with Steam configured wait
     * until Steam names a game, and emulators wait briefly while their configured
     * naming source finishes its first read.
     */
    fun shouldAsk(
        game: Game,
        ownPackage: String,
        setupDone: Boolean,
        hasSteamConfigured: Boolean,
        settling: Boolean,
        snoozed: Boolean,
        alreadyOpen: Boolean,
    ): Boolean {
        if (!setupDone || alreadyOpen || snoozed) return false
        if (game.packageName == ownPackage) return false
        if (game.welcomed || game.app) return false
        if (game.reading == Game.READ_OFF || game.reading == Game.READ_ON_DEMAND) return false
        if (game.detected.isEmpty()) {
            if (hasSteamConfigured) return false
            if (settling) return false
        }
        return true
    }

    /** Which VNDB option starts selected on Step 2: a VN ID, or null for "Not on VNDB / Skip". */
    fun initialSelection(linkedVn: String?, match: VnMatch, results: List<VnResult>): String? {
        if (!linkedVn.isNullOrEmpty() && results.any { it.id == linkedVn }) return linkedVn
        return when (match) {
            is VnMatch.Link -> match.vnId.takeIf { id -> results.any { it.id == id } }
            is VnMatch.Suggest -> match.vnId.takeIf { id -> results.any { it.id == id } }
            VnMatch.None -> null
        }
    }

    /** How [vnId] was linked, for [Game.vndbHow]. */
    fun howFor(vnId: String, match: VnMatch): String = when {
        match is VnMatch.Link && match.vnId == vnId -> match.how
        match is VnMatch.Suggest && match.vnId == vnId -> Game.HOW_SUGGESTED
        else -> Game.HOW_HAND
    }

    /** Short badge on a VNDB result card, or null when none applies. */
    fun badgeFor(vnId: String, linkedVn: String?, match: VnMatch, ready: Boolean): String? = when {
        vnId == linkedVn && ready -> "Linked · Ready"
        vnId == linkedVn -> "Linked"
        match is VnMatch.Link && match.vnId == vnId -> "Best match"
        match is VnMatch.Suggest && match.vnId == vnId -> "Possible match"
        else -> null
    }
}
