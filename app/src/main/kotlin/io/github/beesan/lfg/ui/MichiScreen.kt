// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/** Sending the reading history to a Michi, the study tracker: where it is, the key, the switch, and what goes. */
@Composable
fun MichiScreen(michi: Michi, onBack: () -> Unit) = Page("Michi", onBack) {
    val link by michi.links.collectAsStateWithLifecycle()
    val status by michi.statuses.collectAsStateWithLifecycle()
    val sending by michi.sending.collectAsStateWithLifecycle()
    val tested by michi.tested.collectAsStateWithLifecycle()

    var address by rememberSaveable { mutableStateOf(link.address) }
    // Not saveable: a key half typed stays out of what Android keeps of a page.
    var key by remember { mutableStateOf("") }
    var replacing by rememberSaveable { mutableStateOf(false) }

    val read = MichiAddress.read(address)
    val url = (read as? MichiAddress.Good)?.url
    // The key there is goes only with the address it was given for.
    val kept = link.key.isNotEmpty() && url == link.address
    val asksKey = !kept || replacing
    val keyProblem = MichiAddress.keyProblem(key)
    val unsaved = url != link.address || key.isNotBlank()
    val savable = url != null && keyProblem == null && unsaved && (kept || key.isNotBlank())

    Hint("Michi is a study tracker you run yourself.")
    Group("Connection") {
        SettingText(
            "Address", "Where Michi opens in a browser", address,
            problem = (read as? MichiAddress.Bad)?.why?.takeIf { address.isNotBlank() }, example = "https://michi.example.com", keyboard = KeyboardType.Uri,
        ) { address = it }
        if (asksKey) {
            SettingText("Device key", "Made in Michi, one for each device · only on this device", key, secret = true, problem = keyProblem) { key = it }
        } else {
            Card("Device key", "Saved · only on this device") {
                LfgButton("Replace…", { replacing = true })
                LfgButton("Remove", michi::removeKey)
            }
        }
        Plain {
            Buttons {
                LfgButton(
                    "Save",
                    {
                        url?.let {
                            michi.save(it, key)
                            address = it
                        }
                        key = ""
                        replacing = false
                    },
                    primary = true, enabled = savable,
                )
                LfgButton("Test connection", michi::test, enabled = link.ready && !unsaved && tested?.let { it.ok == null } != true)
            }
            tested?.takeIf { !unsaved }?.let { Said(it.said, warn = it.ok == false) }
        }
    }
    Group("Sending") {
        Card("Send reading to Michi", if (link.ready) "When you stop reading, and twice a day" else "Save an address and a key first") {
            OnOff(link.on, enabled = link.ready, label = "Send reading to Michi", onChange = michi::switch)
        }
        Plain {
            val (said, wrong) = michiStatus(link, status, sending > 0) { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(it)) }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Status", color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Said(said, wrong)
            }
            Buttons { LfgButton("Send now", michi::sendNow, enabled = link.on && sending == 0) }
        }
    }
    Group("What is sent") {
        Card("Lines", "Time, game and number of characters · never the text")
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
