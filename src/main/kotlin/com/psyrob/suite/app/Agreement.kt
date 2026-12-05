package com.psyrob.suite.app

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The user agreement. Raise VERSION when the points change, and everyone is asked to agree again. */
object Agreement {
    const val VERSION = 1
    /** The one-paragraph summary on the setup screen; the rest opens with "Read the full user agreement". */
    const val SHORT = "PSY and M-PSY are testnet coins with no real-world value. You must be 18 or older, and crypto must be legal where you live. Your keys stay on this phone: if you lose them, nobody can recover your wallet."

    /** The main points, shown at the top of the full agreement. */
    val POINTS = listOf(
        "PSYROB is a public test network. PSY and M-PSY have no real-world value, are not an investment, and the network, balances and registrations may be reset when a new version launches.",
        "Holding, using and mining cryptocurrency is legal where I live. I am not in a country or region where it is banned or restricted, I am not a person under sanctions, and I am 18 years or older. I am responsible for following my local laws.",
        "My keys stay only on this phone. Nobody, including the PSYROB team, can recover my wallet, reset my password or reverse a transaction. If I lose my recovery phrase or private key, my wallet is lost forever.",
        "I will never share my recovery phrase or private key, and I will use a new key for PSYROB, never one used on another network (transactions could be replayed).",
        "I check every transaction before I sign it. Signed transactions are final. Sites and dApps I connect to are not run by PSYROB Suite.",
        "Mining uses my phone's processor, battery and data and can make it warm. I mine at my own risk.",
        "If I register an NGO, I am authorised to act for it and its details are true. False records can be challenged, rejected and their bonds burned.",
        "PSYROB Suite is provided as it is, without any warranty, and I use it at my own risk. I have read the full user agreement.",
    )

    /** The full agreement, shown in Settings and from the setup screen. */
    val FULL = listOf(
        "1. What this app is" to "PSYROB Suite is a self-custody wallet, dApp browser, PSY miner and participation tool for the PSYROB test network (chain ID 87870). It is free, open-source software. Using it does not create any account with, or any relationship to, a company.",
        "2. Test network, no value" to "PSYROB is a public testnet. PSY and Mini PSY (M-PSY) are test coins with no real-world value. They are not money, securities, investments or a promise of future value. There is no presale and no airdrop. The network, its balances, registrations, NGO records and votes may be reset when a new version launches. Anyone offering to sell PSY or M-PSY is not connected to PSYROB.",
        "3. Who may use it" to "You may use PSYROB Suite only if you are 18 years or older (or older, if the legal age where you live is higher) and if holding, using and mining cryptocurrency is legal there. You must not use it from a country or region where cryptocurrency or crypto mining is banned or restricted, or if you are a person or organisation under sanctions. You alone are responsible for knowing and following the laws, tax rules and regulations that apply to you.",
        "4. Your wallet and keys" to "Your recovery phrase and private keys are created and stored only on this phone, encrypted by Android. They are never sent to anyone. No one, including the PSYROB team, the developers, NGOs or role holders, can see them, recover your wallet, reset your app password or undo a transaction. If you lose your recovery phrase or private key, or someone else gets it, your wallet and everything in it are lost permanently. Keep offline backups and never type your phrase into a website, chat or email. Use a new key for this network; never reuse a key from another network, because signed transactions could be replayed.",
        "5. Transactions" to "Every transaction and signature is shown to you before you sign it, with a fee estimate, a simulation and risk checks. These checks help but cannot catch every problem. You are responsible for checking what you sign. Signed transactions are final. Network fees are paid in PSY and are not refunded, even if a transaction fails.",
        "6. Mining" to "Mining runs on your phone's processor (Argon2d proof-of-work, 32 MiB of memory per attempt). It uses battery, mobile data and power, can make the phone warm, and may shorten battery life. Finding blocks is a matter of luck; no reward is promised. You mine at your own risk and can stop at any time. Mining in Mini PSY (M-PSY) is a session system run by a pool, not CPU mining.",
        "7. Voting, vouching and NGOs" to "Votes, vouches, locks and registrations are on-chain and public. Vouching locks a bond (currently 1,000 PSY for one year) that is burned if a challenge against the NGO succeeds; vouch only for organisations you know. If you register a Non-Governmental Organisation (NGO), you confirm that you are authorised to act for it and that its name, registration details and dossier are true. Names must follow the network's rules; look-alike names count as the same name. False or misleading records can be challenged and rejected, and the minting fee (currently 100 PSY) is burned and not returned. Elected NGOs and role holders act under the network's on-chain rules.",
        "8. Network rules can change" to "The network's rules, parameters and contracts are set by on-chain governance (NGOs, the DAO and, for a limited time, a development council) and may change through upgrades, which are published with a timelock. Contracts or the whole network can be paused in an emergency for up to 72 hours. Amounts and limits mentioned in this app (fees, bonds, seats) may change with them.",
        "9. Third-party sites and dApps" to "The dApp browser and links can open sites that are not run by PSYROB Suite, including Telegram and X. Their content and actions are their own responsibility. Only use the official links listed in the User Guide; anyone can copy a name or logo.",
        "10. Privacy" to "PSYROB Suite has no account, no ads and no analytics. To show balances and send transactions it contacts the RPC nodes you choose (by default rpc.psyrob.com) and explorer.psyrob.com; like any website, these servers can see your IP address and the public wallet addresses you look up. Your keys, phrase and app password never leave the phone. The mining monitor log stays on the phone, holds no addresses, keys or IP addresses, deletes old entries by itself, and is shared only if you copy it yourself. Everything you do on the blockchain is public by design.",
        "11. No warranty, limited liability" to "PSYROB Suite is provided \"as is\" and \"as available\", without warranties of any kind, including that it is free of errors or fit for a purpose. To the fullest extent the law allows, the developers and contributors are not liable for any loss, including lost coins, lost keys, failed or mistaken transactions, device damage, data use, or acts of third parties, networks or governance.",
        "12. Changes to this agreement" to "This agreement may be updated. When the points change, the app asks you to read and agree again before you continue. If you do not agree, stop using the app; your keys stay on your phone and you can uninstall at any time.",
    )

    fun agreed(c: Context): Boolean = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("agreed", 0) >= VERSION
    fun agree(c: Context) { c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("agreed", VERSION).putLong("agreedAt", System.currentTimeMillis()).apply() }
}

/** The points as a short list, then one tick box for all of them. */
@Composable
fun AgreementBoxes(checked: MutableList<Boolean>) {
    val p = LocalPsy.current
    Text(Agreement.SHORT, color = p.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
    val all = checked.all { it }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { val v = !all; for (i in checked.indices) checked[i] = v }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(all, { v -> for (i in checked.indices) checked[i] = v }, colors = CheckboxDefaults.colors(checkedColor = p.accent, uncheckedColor = p.muted))
        Text("I have read and agree to the user agreement", color = p.text, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.weight(1f))
    }
}

/** Shown once to people who set up the app before the agreement existed, and again when it changes. */
@Composable
fun AgreementScreen(m: Model) {
    val checked = remember { mutableStateListOf(*Array(Agreement.POINTS.size) { false }) }
    PageHead("User agreement", null)
    PCard {
        Muted("Please read and agree to keep using PSYROB Suite.")
        LinkBtn("Read the full user agreement", { m.go("agreementView") }, icon = "info")
        Spacer(Modifier.height(6.dp))
        AgreementBoxes(checked)
        Spacer(Modifier.height(12.dp))
        PButton("I agree", { Agreement.agree(m.act); m.reset("wallet") }, enabled = checked.all { it }, icon = "check")
    }
}

/** Read-only copy for Settings. */
@Composable
fun AgreementView(m: Model) {
    val p = LocalPsy.current
    PageHead("User agreement", { m.back() })
    PCard {
        Text("In short", color = p.text, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Agreement.POINTS.forEach { Row(Modifier.padding(vertical = 4.dp)) { Text("•  ", color = p.accent); Column(Modifier.weight(1f)) { Text(it, color = p.text, fontSize = 14.sp, lineHeight = 20.sp) } } }
        Muted(if (Agreement.agreed(m.act)) "You agreed to these points." else "Not agreed yet.", Modifier.padding(top = 8.dp), size = 12)
    }
    PCard {
        Agreement.FULL.forEach { (h, t) ->
            Text(h, color = p.text, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            Text(t, color = p.text, fontSize = 14.sp, lineHeight = 21.sp)
        }
        Muted("Version ${Agreement.VERSION}. This agreement is not legal advice.", Modifier.padding(top = 12.dp), size = 11)
    }
}
