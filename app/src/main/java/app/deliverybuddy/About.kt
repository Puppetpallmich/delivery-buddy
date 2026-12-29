package app.deliverybuddy

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One license or notice from assets/licenses.txt. */
class LicenseText(val title: String, val about: String, val paragraphs: List<String>) {
    companion object {
        /** Each entry starts with "##### title", then a line on what it covers, then the text. */
        fun parse(all: String): List<LicenseText> = all.replace("\r\n", "\n").split(Regex("(?m)^##### ")).drop(1).map { s ->
            val (title, about, body) = s.split("\n", limit = 3)
            LicenseText(title, about, body.trim('\n').lines().chunked(40).map { it.joinToString("\n") })
        }
        suspend fun load(ctx: Context) = withContext(Dispatchers.IO) { parse(ctx.assets.open("licenses.txt").bufferedReader().use { it.readText() }) }
    }
}

/** Text where [label](https://address) becomes a link. */
@Composable
fun LinkText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) {
    val look = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    Text(buildAnnotatedString {
        var at = 0
        for (m in Regex("""\[(.+?)]\((.+?)\)""").findAll(text)) {
            append(text.substring(at, m.range.first)); at = m.range.last + 1
            withLink(LinkAnnotation.Url(m.groupValues[2], look)) { append(m.groupValues[1]) }
        }
        append(text.substring(at))
    }, modifier, style = style)
}

/** The credit openrouteservice asks for. Shown with its drive times and on the About page. */
const val ORS_CREDIT = "© [openrouteservice](https://openrouteservice.org) by [HeiGIT](https://heigit.org) | Data from [OpenStreetMap](https://www.openstreetmap.org/copyright)"

fun LazyListScope.aboutPage(texts: List<LicenseText>, opened: Int?, onOpen: (Int?) -> Unit) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Delivery Buddy, version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
            Text("This is an independent app. It isn't affiliated with or endorsed by any of the projects or companies named here.")

            HorizontalDivider()
            Text("Credits", style = MaterialTheme.typography.titleMedium)
            LinkText("Stop order: [route-planner](https://github.com/randomfox/route-planner), copyright (c) 2026 randomfox, MIT License.")
            LinkText("Drive times, when you add a key: $ORS_CREDIT. The results are licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Map data is available under the [Open Database License](https://opendatacommons.org/licenses/odbl/1-0/).")
            LinkText("Reading photos: Google [ML Kit](https://developers.google.com/ml-kit/terms).")
            Text("Finding addresses: the lookup service built into your phone, usually Google's.")
            Text("Directions: the Google Maps app. Google Maps is a trademark of Google LLC.")
            Text("Built with AndroidX, Jetpack Compose and Kotlin, under the Apache License 2.0.")

            HorizontalDivider()
            Text("Privacy", style = MaterialTheme.typography.titleMedium)
            Text("Delivery details are saved only on this phone. They're deleted when you end the run, or after 12 hours without changes. This app has no ads, accounts or tracking of its own.")
            LinkText("Photos are read on the phone and never sent anywhere. Google's ML Kit does send Google technical data about how it runs, such as the phone model, app version, speed and errors, but not your photos or the text in them. See [Google's privacy policy](https://policies.google.com/privacy).")
            Text("Addresses go to your phone's address lookup service and to Google Maps. With an openrouteservice key, the stops' map locations go to HeiGIT, without names, phone numbers or written addresses.")
            Text("The app checks GitHub for new versions.")

            HorizontalDivider()
            Text("License texts", style = MaterialTheme.typography.titleMedium)
            Text("Tap one to read it. These work without a connection.")
        }
    }
    texts.forEachIndexed { i, t ->
        item(key = "license$i") {
            Column(Modifier.fillMaxWidth().clickable { onOpen(if (opened == i) null else i) }.padding(vertical = 6.dp)) {
                Text(t.title, color = MaterialTheme.colorScheme.primary)
                if (opened == i) Text(t.about, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (opened == i) items(t.paragraphs) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
