package com.psyrob.suite.app

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The three ways to set up the suite. Each can be changed later in Settings → App setup; nothing is lost. */
val SETUP_MODES = listOf(
    Triple("wallet", "Wallet only", "Send, receive and hold PSY, use dApps, and vote for NGOs. No mining."),
    Triple("miner", "Wallet + Mining", "Everything in Wallet, plus PSY mining on this phone, miner registration and vouching for NGOs."),
    Triple("ngo", "Non-Governmental Organisation (NGO)", "Full setup for an organisation: this wallet is the NGO. Mine, register, publish the dossier, get attested, stand for election and claim rewards."),
)

@Composable
fun SetupModePicker(m: Model) {
    val p = LocalPsy.current
    for ((id, title, sub) in SETUP_MODES) {
        val on = m.mode == id
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                .border(if (on) 2.dp else 1.dp, if (on) p.accent else p.line, RoundedCornerShape(14.dp))
                .clickable { m.chooseMode(id) }.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(on, { m.chooseMode(id) }, colors = RadioButtonDefaults.colors(selectedColor = p.accent, unselectedColor = p.muted))
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = p.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(sub, color = p.muted, fontSize = 12.5.sp, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
fun SetupModeScreen(m: Model) {
    PageHead("App setup", { m.back() })
    PCard {
        Muted("Choose how you use PSYROB Suite. You can switch at any time: your wallet, accounts and settings stay the same.")
        Spacer(Modifier.height(10.dp))
        SetupModePicker(m)
    }
}
