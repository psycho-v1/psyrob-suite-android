package com.psyrob.suite.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The in-app User Guide. Its text lives in assets/guide.json (sections of headings, paragraphs, steps, bullets, notes
 * and links), so the guide can be updated for new network rules without touching the screens.
 */
object Guide {
    @Volatile private var cached: JSONObject? = null

    fun load(c: Context): JSONObject = cached ?: synchronized(this) {
        cached ?: try {
            JSONObject(c.assets.open("guide.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (e: Exception) {
            JSONObject().put("sections", JSONArray()).put("disclaimer", "The guide could not be loaded: " + e.message)
        }.also { cached = it }
    }

    /** Every text of a block, for search. */
    fun text(b: JSONObject): String = buildString {
        for (k in listOf("h", "p", "note")) if (b.has(k)) append(b.optString(k)).append(' ')
        for (k in listOf("steps", "bullets")) b.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) append(a.optString(i)).append(' ') }
        b.optJSONObject("link")?.let { append(it.optString("label")).append(' ').append(it.optString("url")) }
    }
}

@Composable
fun GuideScreen(m: Model, section: String?) {
    val p = LocalPsy.current
    val g = remember { Guide.load(m.act) }
    val sections = g.optJSONArray("sections")?.objects() ?: emptyList()
    var q by remember { mutableStateOf("") }
    val sec = sections.firstOrNull { it.optString("id") == section }

    PageHead(sec?.optString("title") ?: "User guide", { m.back() })
    Field(q, { q = it }, placeholder = "Search the guide", trailing = if (q.isNotEmpty()) ({ IconBtn("close", "Clear search", { q = "" }) }) else null)
    Spacer(Modifier.height(10.dp))

    val query = q.trim().lowercase(Locale.ROOT)
    if (query.length >= 2) {
        var hits = 0
        for (s in sections) {
            val blocks = s.optJSONArray("blocks")?.objects() ?: continue
            val found = blocks.filter { Guide.text(it).lowercase(Locale.ROOT).contains(query) }
            if (found.isEmpty()) continue
            hits += found.size
            PCard {
                Item(s.optString("title"), "${found.size} match(es) · open section", onClick = { q = ""; m.go("guide", mapOf("section" to s.optString("id"))) },
                    lead = { PIcon(s.optString("icon", "info"), size = 22.dp) }, trailing = { PIcon("chevron-right", tint = p.muted, size = 18.dp) })
                for (b in found.take(6)) { Spacer(Modifier.height(6.dp)); GuideBlock(m, b, query) }
            }
        }
        if (hits == 0) PCard { Muted("Nothing found for \"${q.trim()}\". Try another word, such as vote, vouch, mint or claim.") }
        return
    }

    if (sec == null) {
        PCard { NoteBox(g.optString("disclaimer"), danger = true) }
        PCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            for ((i, s) in sections.withIndex()) {
                if (i > 0) Divider()
                Item(s.optString("title"), s.optString("summary"), onClick = { m.go("guide", mapOf("section" to s.optString("id"))) },
                    lead = { PIcon(s.optString("icon", "info"), size = 24.dp) }, trailing = { PIcon("chevron-right", tint = p.muted, size = 18.dp) })
            }
        }
        PCard {
            CardTitle("Key facts")
            g.optJSONArray("facts")?.let { a ->
                for (i in 0 until a.length()) {
                    val f = a.optJSONArray(i) ?: continue
                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Text(f.optString(0), color = p.muted, fontSize = 12.sp)
                        RichText(m, f.optString(1), 14)
                    }
                }
            }
        }
        PCard {
            CardTitle("Official links")
            g.optJSONArray("links")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { l -> LinkBtn(l.optString(0), { m.open(l.optString(1)) }, icon = "external") } }
        }
        Muted("Guide version ${g.optInt("version")} · updated ${g.optString("updated")}", Modifier.padding(horizontal = 4.dp), size = 11)
        return
    }

    PCard {
        Muted(sec.optString("summary"), size = 13)
        for (b in sec.optJSONArray("blocks")?.objects() ?: emptyList()) GuideBlock(m, b, null)
    }
    PCard { Muted(g.optString("disclaimer"), size = 12) }
    // previous / next section
    val idx = sections.indexOf(sec)
    Row {
        if (idx > 0) LinkBtn("‹ " + sections[idx - 1].optString("title"), { m.back(); m.go("guide", mapOf("section" to sections[idx - 1].optString("id"))) })
        Spacer(Modifier.weight(1f))
        if (idx < sections.size - 1) LinkBtn(sections[idx + 1].optString("title") + " ›", { m.back(); m.go("guide", mapOf("section" to sections[idx + 1].optString("id"))) })
    }
}

/** Text in which https:// addresses can be tapped; they open outside the app like other explorer links. */
@Composable
private fun RichText(m: Model, t: String, size: Int, bold: Boolean = false) {
    val p = LocalPsy.current
    val re = Regex("https://[A-Za-z0-9./_?=&%#-]+[A-Za-z0-9/]")
    val s = buildAnnotatedString {
        var at = 0
        for (hit in re.findAll(t)) {
            append(t.substring(at, hit.range.first))
            val url = hit.value
            withLink(LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = p.accent, textDecoration = TextDecoration.Underline))) { m.open(url) }) { append(url) }
            at = hit.range.last + 1
        }
        append(t.substring(at))
    }
    Text(s, color = p.text, fontSize = size.sp, lineHeight = (size + 7).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

@Composable
private fun GuideBlock(m: Model, b: JSONObject, highlight: String?) {
    val p = LocalPsy.current
    when {
        b.has("h") -> Text(b.optString("h"), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
        b.has("p") -> Column(Modifier.padding(vertical = 5.dp)) { RichText(m, b.optString("p"), 15) }
        b.has("note") -> Column(Modifier.padding(vertical = 6.dp)) { NoteBox(b.optString("note")) }
        b.has("steps") -> {
            val a = b.optJSONArray("steps")!!
            for (i in 0 until a.length()) Row(Modifier.padding(vertical = 4.dp)) {
                Text("${i + 1}.", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.widthIn(min = 26.dp))
                Column(Modifier.weight(1f)) { RichText(m, a.optString(i), 15) }
            }
        }
        b.has("bullets") -> {
            val a = b.optJSONArray("bullets")!!
            for (i in 0 until a.length()) Row(Modifier.padding(vertical = 3.dp)) {
                Text("•", color = p.accent, fontSize = 15.sp, modifier = Modifier.width(18.dp))
                Column(Modifier.weight(1f)) { RichText(m, a.optString(i), 15) }
            }
        }
        b.has("link") -> b.optJSONObject("link")?.let { l -> LinkBtn(l.optString("label"), { m.open(l.optString("url")) }, icon = "external") }
    }
}
