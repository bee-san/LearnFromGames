// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beesan.lfg.michi.Michi
import io.github.beesan.lfg.michi.MichiAddress
import io.github.beesan.lfg.michi.MichiLink
import io.github.beesan.lfg.michi.MichiStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The Michi page's one line on how sending goes, and whether it is about something wrong. */
internal fun michiStatus(link: MichiLink, status: MichiStatus, sending: Boolean, time: (Long) -> String): Pair<String, Boolean> = when {
    !link.on -> "Off · nothing is sent" to false
    sending -> "Sending…" to false
    status.trouble.isNotEmpty() -> (status.trouble + if (status.again) " LFG tries again by itself." else " Then press Send now.") to true
    status.leftOut.isNotEmpty() -> "Sent ${time(status.sentAt)}, but Michi left something out: ${status.leftOut}" to true
    status.sentAt == 0L -> "Nothing sent yet" to false
    else -> "Last sent ${time(status.sentAt)}" to false
}

/** What switching on the text of lines means, said next to the switch whether it is on or off. */
internal fun michiTextDetail(link: MichiLink): String =
    if (link.ready) "What you read on screen then goes to ${link.address}, past lines too. Michi counts the words in it." else "Save an address first"

/** Sending the reading history to a Michi, the study tracker: where it is, the switch, and what goes. */
@Composable
fun MichiScreen(michi: Michi, onBack: () -> Unit) = Page("Michi", onBack) {
    val link by michi.links.collectAsStateWithLifecycle()
    val status by michi.statuses.collectAsStateWithLifecycle()
    val sending by michi.sending.collectAsStateWithLifecycle()
    val tested by michi.tested.collectAsStateWithLifecycle()

    var address by rememberSaveable { mutableStateOf(link.address) }

    val read = MichiAddress.read(address)
    val url = (read as? MichiAddress.Good)?.url
    val unsaved = url != link.address

    Hint("Michi is a study tracker you run yourself.")
    Group("Connection") {
        SettingText(
            "Address", "Where Michi opens in a browser", address,
            problem = (read as? MichiAddress.Bad)?.why?.takeIf { address.isNotBlank() }, example = "https://michi.example.com", keyboard = KeyboardType.Uri,
        ) { address = it }
        Plain {
            Buttons {
                LfgButton(
                    "Save",
                    {
                        url?.let {
                            michi.save(it)
                            address = it
                        }
                    },
                    primary = true, enabled = url != null && unsaved,
                )
                LfgButton("Test connection", michi::test, enabled = link.ready && !unsaved && tested?.let { it.ok == null } != true)
            }
            tested?.takeIf { !unsaved }?.let { Said(it.said, warn = it.ok == false) }
        }
    }
    Group("Sending") {
        Card("Send reading to Michi", if (link.ready) "Every half hour while you read, and when you stop" else "Save an address first") {
            OnOff(link.on, enabled = link.ready, label = "Send reading to Michi", onChange = michi::switch)
        }
        Card("Send the text of lines", michiTextDetail(link)) {
            OnOff(link.text, enabled = link.ready, label = "Send the text of lines", onChange = michi::switchText)
        }
        Plain {
            val (said, wrong) = michiStatus(link, status, sending > 0) { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(it)) }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Status", color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Said(said, wrong)
            }
            Buttons { LfgButton("Send now", michi::sendNow, enabled = link.on && sending == 0) }
        }
        Card("Send everything again", "If Michi lost its data · nothing is added twice") {
            LfgButton("Send again", michi::sendAll, enabled = link.on && sending == 0)
        }
    }
    Group("What is sent") {
        Card("Lines", if (link.text) "Time, game, number of characters and the text" else "Time, game and number of characters · not the text")
        Card("Cards", "Time, line and whether Anki has it · never the word")
        Card("Games and apps", "Titles of those the lines are from")
    }
    Hint("All your Japanese reading so far, then what is new. Menus, the tutorial and other languages stay here, and so do apps left out of reading time.")
}

/** What was found, read out by a screen reader as it changes. */
@Composable
private fun Said(text: String, warn: Boolean) = Text(
    text, color = if (warn) Lfg.Warn else Lfg.Dim, fontSize = 14.sp, lineHeight = 20.sp,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)
