package com.psyrob.suite.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.psyrob.suite.core.Abi
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the participation tab shows; loaded together so the steps agree with each other. */
private class JoinData(val acct: JSONObject, val rounds: JSONArray, val ngos: JSONArray)

/** Screenshot tests set this to show the tab without a network. */
var joinPreviewForTests: Triple<JSONObject, JSONArray, JSONArray>? = null

private fun psy(wei: String?): String = try { fmtAmt(Abi.units(BigInteger(wei ?: "0"), 18)) } catch (_: Exception) { "–" }
private fun big(s: String?): BigInteger = try { BigInteger(s ?: "0") } catch (_: Exception) { BigInteger.ZERO }
private val dateFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())

/** The participation tab: register the miner, lock PSY, vote for NGOs, vouch for NGOs. */
@Composable
fun ParticipateScreen(m: Model, s: Snap) {
    val p = LocalPsy.current
    var reload by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf<JoinData?>(null) }
    var loadErr by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val onPsyrob = s.chainId == WalletData.PSYROB_CHAIN
    val me = s.address

    LaunchedEffect(me, s.chainId, reload) {
        if (!onPsyrob || me == null || m.mode == "ngo") return@LaunchedEffect
        loadErr = null
        try {
            val pv = joinPreviewForTests
            data = if (pv != null) JoinData(pv.first, pv.second, pv.third) else m.io {
                val j = Participate(m.api)
                JoinData(j.account(me), j.openRounds(me), j.waitingNgos())
            }
        } catch (e: Exception) { loadErr = "Could not load: " + (e.message ?: e.toString()) }
    }

    /** Confirm and send one participation transaction, then refresh the tab a little later. */
    fun send(a: Action, title: String, prep: (Participate) -> WalletApi.Pending) {
        a.run {
            note = null
            val hash = m.io { val pend = prep(Participate(m.api)); TxConfirm.run(m.act, m.api, pend, title) }
            if (hash != null) {
                note = "Sent. This page updates by itself once it is in a block (usually under a minute)."
                m.assets = null
                m.launch { delay(8000); reload++; delay(20000); reload++ }
            }
        }
    }

    PCard {
        Text(when (m.mode) { "ngo" -> "NGO on PSYROB"; "wallet" -> "Vote on PSYROB"; else -> "Take part in PSYROB" }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
        Spacer(Modifier.height(6.dp))
        Muted(when (m.mode) {
            "ngo" -> "Take your Non-Governmental Organisation (NGO) from mining to an elected seat, step by step. Every transaction is shown to you before it is signed."
            "wallet" -> "Lock PSY and vote for the NGOs you trust. Every transaction is shown to you before it is signed."
            else -> "Register as a miner, vote in the NGO election and vouch for NGOs you trust. Everything runs from this wallet, and every transaction is shown to you before it is signed."
        })
        Spacer(Modifier.height(8.dp))
        Muted("This is the PSYROB testnet: tokens and registrations here have no monetary value.", size = 12)
        if (note != null) { Spacer(Modifier.height(10.dp)); NoteBox(note!!) }
    }

    if (!onPsyrob) {
        PCard {
            NoteBox("These actions work only on the PSYROB network. You are on ${s.netName} now.")
            Spacer(Modifier.height(10.dp))
            PButton("Switch to PSYROB network", { m.launch { m.io { m.api.data.setActiveChain(WalletData.PSYROB_CHAIN) }; m.assets = null; m.changed() } }, icon = "network")
        }
        return
    }
    if (s.watchOnly) PCard { NoteBox("The selected account is watch-only. To take part, choose an account whose key is on this phone.", danger = true) }

    // the NGO setup shows the NGO steps; the others the user / miner steps
    val walletOnly = m.mode == "wallet"
    if (m.mode == "ngo") { NgoPanel(m, s); return }

    val d = data
    if (d == null) {
        PCard {
            if (loadErr != null) { ErrText(loadErr); LinkBtn("Try again", { reload++ }, icon = "refresh") }
            else Muted("Reading your details from the network…")
        }
        return
    }
    val acct = d.acct
    val registered = acct.optBoolean("registered")
    val mined = big(acct.optString("mined"))
    val weeks = big(acct.optString("weeks"))
    val balance = big(acct.optString("balance"))
    val locked = big(acct.optString("locked"))

    // ---- status
    PCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { CardTitle("Your status") }
            LinkBtn("Refresh", { reload++ }, icon = "refresh")
        }
        Kv("Account", s.account.optString("name") + " · " + short(me))
        Kv("Blue blocks mined", mined.toString())
        Kv("Weeks with mining", weeks.toString())
        Kv("Balance", psy(balance.toString()) + " PSY")
        Kv("Locked for voting", psy(locked.toString()) + " PSY")
        Kv("Miner registration", if (registered) "Done" else "Not yet")
        if (loadErr != null) ErrText(loadErr)
    }

    // ---- step 1: register
    val reg = rememberAction()
    if (!walletOnly) PCard {
        StepTitle(1, "Register as miner", registered)
        if (registered) Muted("Your miner address is registered. This is permanent; nothing more to do.")
        else {
            Muted("Registration is free apart from a small network fee (usually under 0.01 PSY). This address must have mined at least one blue block. Registration is permanent and cannot be undone.")
            Spacer(Modifier.height(12.dp))
            if (mined.signum() == 0) {
                NoteBox("This address has not mined a blue block yet. Start mining in the Mine tab and come back after your first block.")
                Spacer(Modifier.height(10.dp))
                PButton("Go to mining", { m.tab("mine") }, kind = Kind.Ghost, icon = "mine")
            } else {
                PButton("Register as miner", { send(reg, "Register as miner") { it.prepareRegister() } },
                    enabled = !s.watchOnly, busy = reg.busy, busyText = "Checking", icon = "check")
            }
            ErrText(reg.err)
        }
    }

    // ---- step 2: lock PSY for voting
    val lockA = rememberAction()
    val unlockA = rememberAction()
    var amount by remember { mutableStateOf("") }
    PCard {
        StepTitle(if (walletOnly) 1 else 2, "Lock PSY for voting", locked.signum() > 0)
        Muted("Your vote weight in the NGO election is your locked PSY. A ballot counts up to your average locked PSY over the last 30 days, so lock early. Locked PSY stays held until the ballot closes; then you can unlock it.")
        Field(amount, { amount = it.trim() }, label = "Amount (PSY)", placeholder = "e.g. 100", keyboard = KeyboardType.Decimal, trailing = {
            LinkBtn("Max", {
                val v = BigDecimal(balance).movePointLeft(18).subtract(BigDecimal("0.05")).max(BigDecimal.ZERO).setScale(4, java.math.RoundingMode.DOWN).stripTrailingZeros()
                amount = v.toPlainString()
            })
        })
        Muted("Available: ${psy(balance.toString())} PSY · Locked: ${psy(locked.toString())} PSY", Modifier.padding(top = 6.dp), size = 12)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PButton("Lock", {
                val wei = try { Abi.parseUnits(amount, 18) } catch (e: Exception) { lockA.err = e.message; null }
                if (wei != null) send(lockA, "Lock PSY for voting") { it.prepareLock(wei) }
            }, Modifier.weight(1f), enabled = !s.watchOnly && amount.isNotEmpty(), busy = lockA.busy, busyText = "Checking", icon = "lock")
            PButton("Unlock", {
                val wei = try { Abi.parseUnits(amount, 18) } catch (e: Exception) { unlockA.err = e.message; null }
                if (wei != null) send(unlockA, "Unlock PSY") { it.prepareUnlock(wei) }
            }, Modifier.weight(1f), kind = Kind.Ghost, enabled = !s.watchOnly && amount.isNotEmpty() && locked.signum() > 0, busy = unlockA.busy, busyText = "Checking")
        }
        ErrText(lockA.err); ErrText(unlockA.err)
    }

    // ---- step 3: vote for NGOs
    PCard {
        StepTitle(if (walletOnly) 2 else 3, "Vote in the NGO election", (0 until d.rounds.length()).any { d.rounds.optJSONObject(it).optBoolean("voted") })
        Muted("Pick every NGO you trust: each approval gets weight equal to your locked PSY. The NGOs with the most approval win seats for one year.")
        if (d.rounds.length() == 0) Muted("No election round is open now.", Modifier.padding(top = 10.dp))
        for (r in d.rounds.objects()) RoundBox(m, s, r, locked) { a, round, picked -> send(a, "NGO election vote") { it.prepareVote(round, picked) } }
    }

    // ---- step 4: vouch
    val rules = acct.optJSONObject("vouchRules") ?: JSONObject()
    val minBlocks = big(rules.optString("minBlocks", "100"))
    val minWeeks = big(rules.optString("minWeeks", "4"))
    val bond = big(rules.optString("bond", "1000000000000000000000"))
    val cap = big(rules.optString("cap", "10"))
    val vouches = big(acct.optString("vouches"))
    val made = acct.optJSONArray("vouchesMade") ?: JSONArray()
    val madeSet = (0 until made.length()).map { i ->
        val o = made.opt(i)
        (if (o is JSONObject) o.optString("ngo", o.optString("address")) else o.toString()).lowercase(Locale.ROOT)
    }.toSet()
    val checks = listOf(
        registered to "Registered as a miner",
        (mined >= minBlocks) to "At least $minBlocks blue blocks (you: $mined)",
        (weeks >= minWeeks) to "Mined in at least $minWeeks different weeks (you: $weeks)",
        (balance >= bond) to "${psy(bond.toString())} PSY bond per vouch",
        (vouches < cap) to "At most $cap vouches at a time (you: $vouches)",
        (acct.optInt("ngo") == 0 && !acct.optBoolean("roleHolder")) to "Not an NGO or role-holder wallet",
    )
    val canVouch = checks.all { it.first } && !s.watchOnly
    if (!walletOnly) PCard {
        StepTitle(4, "Vouch for an NGO (optional)", madeSet.isNotEmpty())
        Muted("Vouch only for NGOs you really know and trust. With vouches from five miners an NGO is attested and can stand for election. Each vouch locks ${psy(bond.toString())} PSY for one year; if a challenge against the NGO succeeds, that bond is burned.")
        Spacer(Modifier.height(8.dp))
        for ((ok, t) in checks) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
            PIcon(if (ok) "check" else "close", tint = if (ok) p.ok else p.bad, size = 16.dp); Spacer(Modifier.width(8.dp))
            Text(t, fontSize = 13.sp, color = p.text)
        }
        Spacer(Modifier.height(8.dp))
        if (d.ngos.length() == 0) Muted("No NGO is waiting for attestation now.", Modifier.padding(top = 4.dp))
        for (n in d.ngos.objects()) {
            val addr = n.optString("address")
            val done = addr.lowercase(Locale.ROOT) in madeSet
            val va = rememberAction()
            Divider()
            Item(n.optString("name").ifEmpty { short(addr) }, listOf(n.optString("country"), short(addr), "vouches ${n.optInt("vouches")}/5").filter { it.isNotEmpty() }.joinToString(" · "), trailing = {
                if (done) Badge("Vouched", "ok")
                else PButton("Vouch", { send(va, "Vouch for NGO") { it.prepareVouch(addr, n.optString("name"), bond) } },
                    Modifier.width(110.dp), enabled = canVouch && n.optInt("vouches") < 5, busy = va.busy, busyText = "…", height = 40.dp)
            })
            ErrText(va.err)
        }
    }

    // ---- more on the explorer
    PCard {
        CardTitle("More on the explorer")
        Muted("These open explorer pages. Sending transactions there needs a browser wallet (or open them in the Browser tab).", size = 12)
        Spacer(Modifier.height(6.dp))
        LinkBtn("Full details of my account", { m.open(Settings.EXPLORER + "/account?address=" + me) }, icon = "external")
        LinkBtn("Vote on proposals (governance)", { m.open(Settings.EXPLORER + "/governance") }, icon = "external")
        LinkBtn("All election rounds", { m.open(Settings.EXPLORER + "/election-rounds") }, icon = "external")
        LinkBtn("Run an NGO? Change the app setup", { m.go("setup") }, icon = "shield")
        LinkBtn("User guide", { m.go("guide", mapOf("section" to "users")) }, icon = "info")
    }
}

@Composable
private fun StepTitle(n: Int, title: String, done: Boolean) {
    val p = LocalPsy.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        Text(if (done) "✓" else n.toString(), color = if (done) p.ok else p.accent, fontWeight = FontWeight.Bold, fontSize = 16.sp,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).padding(end = 10.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.weight(1f))
        if (done) Badge("Done", "ok")
    }
}

@Composable
private fun RoundBox(m: Model, s: Snap, r: JSONObject, locked: BigInteger, onVote: (Action, Long, List<String>) -> Unit) {
    val p = LocalPsy.current
    val id = r.optLong("id")
    val picked = remember(id) { mutableStateListOf<String>() }
    val a = rememberAction()
    val cands = r.optJSONArray("candidates")?.objects() ?: emptyList()
    Spacer(Modifier.height(12.dp))
    Divider()
    Spacer(Modifier.height(10.dp))
    Text("Round $id · term ${r.optLong("term")}", fontWeight = FontWeight.Bold, color = p.text, fontSize = 15.sp)
    Muted("Closes ${dateFmt.format(Date(r.optLong("closes") * 1000))} · ${r.optLong("seats")} seats · ${r.optLong("ballots")} ballots", size = 12)
    Muted("Your ballot weight now: ${psy(r.optString("weight", "0"))} PSY", size = 12)
    if (r.optBoolean("voted")) { Spacer(Modifier.height(8.dp)); Badge("You voted in this round", "ok"); return }
    if (cands.isEmpty()) { Muted("No candidates yet. Attested NGOs appear here when they stand.", Modifier.padding(top = 8.dp)); return }
    Spacer(Modifier.height(6.dp))
    for (c in cands) {
        val addr = c.optString("address")
        val on = addr in picked
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (on) picked.remove(addr) else picked.add(addr) }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, { if (it) picked.add(addr) else picked.remove(addr) }, colors = CheckboxDefaults.colors(checkedColor = p.accent, uncheckedColor = p.muted))
            Column(Modifier.weight(1f)) {
                Text(c.optString("name").ifEmpty { short(addr) }, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Muted(listOf(c.optString("country"), short(addr)).filter { it.isNotEmpty() }.joinToString(" · "), size = 12)
            }
        }
    }
    if (locked.signum() == 0) Muted("Lock PSY above before voting.", Modifier.padding(top = 6.dp), size = 12)
    Spacer(Modifier.height(10.dp))
    PButton(if (picked.isEmpty()) "Choose NGOs" else "Vote for ${picked.size} NGO(s)", { onVote(a, id, picked.toList()) },
        enabled = picked.isNotEmpty() && !s.watchOnly, busy = a.busy, busyText = "Checking", icon = "check")
    ErrText(a.err)
}
