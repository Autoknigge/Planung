package de.autoknigge.planung

import android.app.Activity
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { PlanungTheme { Root() } }
        // Startanzeige nur beim frischen Start, nicht nach einer Drehung
        if (savedInstanceState == null) Ads.showStartAd(this)
    }
}

private fun Context.activity(): Activity? {
    var c = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun Root() {
    val ctx = LocalContext.current
    val plans = remember { mutableStateListOf<Plan>().apply { addAll(Store.load(ctx).sortedByDescending { it.updated }) } }
    var openId by remember { mutableStateOf<String?>(null) }
    var photoMode by remember { mutableStateOf(false) }

    var folderOk by remember { mutableStateOf(Backup.tree(ctx) != null) }
    var skipAsk by remember { mutableStateOf(false) }
    var leaveEditor by remember { mutableStateOf(false) }
    var exitDlg by remember { mutableStateOf(false) }

    fun persist() {
        val list = plans.toList()
        Store.save(ctx, list)
        if (Backup.tree(ctx) != null) Backup.write(ctx, Store.toJson(list))
    }

    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            Backup.setTree(ctx, uri)
            folderOk = true
            // vorhandene Sicherung im Ordner einlesen (nach Neuinstallation): fehlende Pläne ergänzen
            val txt = Backup.read(ctx, uri)
            var added = 0
            if (txt != null) Store.parse(txt).forEach { pl ->
                if (plans.none { it.id == pl.id }) { plans.add(pl); added++ }
            }
            if (added > 0) {
                val sorted = plans.sortedByDescending { it.updated }
                plans.clear(); plans.addAll(sorted)
                android.widget.Toast.makeText(ctx, "$added Plan/Pläne aus der Sicherung wiederhergestellt", android.widget.Toast.LENGTH_LONG).show()
            }
            persist()
        }
    }

    if (!folderOk && !skipAsk) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Sicherungsordner wählen") },
            text = { Text("Damit deine Pläne auch nach einer Neuinstallation nicht verloren gehen, sichert Planung sie in einen Ordner deiner Wahl (z. B. Dokumente → Planung). Nach einer Neuinstallation wählst du denselben Ordner wieder aus, dann werden die Pläne zurückgeholt.") },
            confirmButton = { TextButton(onClick = { try { folderPicker.launch(null) } catch (e: Exception) {} }) { Text("Ordner wählen") } },
            dismissButton = { TextButton(onClick = { skipAsk = true }) { Text("Jetzt nicht") } }
        )
    }
    if (leaveEditor) {
        AlertDialog(
            onDismissRequest = { leaveEditor = false },
            title = { Text("Plan speichern?") },
            text = { Text("Der Plan wird gespeichert" + if (folderOk) " und in den Sicherungsordner geschrieben." else ".") },
            confirmButton = { TextButton(onClick = { leaveEditor = false; openId = null }) { Text("Speichern") } },
            dismissButton = { TextButton(onClick = { leaveEditor = false }) { Text("Weiter bearbeiten") } }
        )
    }
    if (exitDlg) {
        AlertDialog(
            onDismissRequest = { exitDlg = false },
            title = { Text("Planung beenden?") },
            text = { Text("Alle Pläne werden vorher gesichert.") },
            confirmButton = { TextButton(onClick = { exitDlg = false; persist(); ctx.activity()?.finish() }) { Text("Sichern & beenden") } },
            dismissButton = { TextButton(onClick = { exitDlg = false }) { Text("Bleiben") } }
        )
    }

    Column(Modifier.fillMaxSize().background(Forest).systemBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val open = plans.firstOrNull { it.id == openId }
            if (photoMode) {
                PhotoImportScreen(
                    onDone = { p ->
                        plans.add(0, p)
                        persist()
                        photoMode = false
                        openId = p.id
                    },
                    onBack = { photoMode = false }
                )
            } else if (open == null) {
                BackHandler { exitDlg = true }
                ListScreen(
                    onPickFolder = { try { folderPicker.launch(null) } catch (e: Exception) {} },
                    onPhoto = { photoMode = true },
                    plans = plans,
                    onOpen = { openId = it.id },
                    onCreate = { name ->
                        val p = Plan(name = name)
                        plans.add(0, p)
                        persist()
                        openId = p.id
                    },
                    onRename = { p, n ->
                        val i = plans.indexOfFirst { it.id == p.id }
                        if (i >= 0) { plans[i] = p.copy(name = n); persist() }
                    },
                    onCopy = { p ->
                        plans.add(0, p.copy(id = java.util.UUID.randomUUID().toString(), name = p.name + " (Kopie)", updated = System.currentTimeMillis()))
                        persist()
                    },
                    onDelete = { p -> plans.removeAll { it.id == p.id }; persist() },
                    onImport = { list ->
                        list.forEach { plans.add(0, it.copy(id = java.util.UUID.randomUUID().toString(), updated = System.currentTimeMillis())) }
                        persist()
                    }
                )
            } else {
                BackHandler { leaveEditor = true }
                EditorScreen(
                    plan = open,
                    onSave = { p ->
                        val i = plans.indexOfFirst { it.id == p.id }
                        if (i >= 0) { plans[i] = p; persist() }
                    },
                    onBack = { leaveEditor = true }
                )
            }
        }
        if (!photoMode && plans.none { it.id == openId }) FooterLinks()
        AdBanner()
    }
}

/** Datenschutz und Impressum immer sichtbar am Fuß der Planliste. */
@Composable
private fun FooterLinks() {
    val ctx = LocalContext.current
    fun open(url: String) { try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) {} }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.TextButton(onClick = { open("https://autoknigge.de/planung/datenschutz.html") }) { Text("Datenschutz", color = Ink, fontSize = 13.sp) }
        Text("·", color = Ink)
        androidx.compose.material3.TextButton(onClick = { open("https://autoknigge.de/impressum.html") }) { Text("Impressum", color = Ink, fontSize = 13.sp) }
    }
}

@Composable
private fun AdBanner() {
    val ctx = LocalContext.current
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { c ->
            LinearLayout(c).also { box ->
                box.orientation = LinearLayout.VERTICAL
                c.activity()?.let { Ads.attach(it, box) }
            }
        }
    )
}

@Composable
private fun ListScreen(
    onPickFolder: () -> Unit,
    onPhoto: () -> Unit,
    plans: List<Plan>,
    onOpen: (Plan) -> Unit,
    onCreate: (String) -> Unit,
    onRename: (Plan, String) -> Unit,
    onCopy: (Plan) -> Unit,
    onDelete: (Plan) -> Unit,
    onImport: (List<Plan>) -> Unit
) {
    val ctx = LocalContext.current
    var newDlg by remember { mutableStateOf(false) }
    var renameFor by remember { mutableStateOf<Plan?>(null) }
    var deleteFor by remember { mutableStateOf<Plan?>(null) }
    var menu by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val list = try {
                ctx.contentResolver.openInputStream(uri)?.use { Store.parse(it.bufferedReader().readText()) } ?: emptyList()
            } catch (e: Exception) { emptyList() }
            if (list.isEmpty()) android.widget.Toast.makeText(ctx, "Diese Datei enthält keinen Plan.", android.widget.Toast.LENGTH_LONG).show()
            else {
                onImport(list)
                android.widget.Toast.makeText(ctx, if (list.size == 1) "Plan geöffnet" else "${list.size} Pläne geöffnet", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Menü", tint = Ink) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Plan aus Sicherungsdatei öffnen") }, onClick = {
                        menu = false
                        try { picker.launch(arrayOf("*/*")) } catch (e: Exception) {}
                    })
                    DropdownMenuItem(text = { Text("Sicherungsordner wählen / wiederherstellen") }, onClick = {
                        menu = false
                        onPickFolder()
                    })
                    DropdownMenuItem(text = { Text("Werbe-Einstellungen") }, onClick = {
                        menu = false
                        ctx.activity()?.let { Ads.showPrivacyOptions(it) }
                    })
                    DropdownMenuItem(text = { Text("Datenschutz") }, onClick = {
                        menu = false
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://autoknigge.de/planung/datenschutz.html"))) } catch (e: Exception) {}
                    })
                    DropdownMenuItem(text = { Text("Impressum") }, onClick = {
                        menu = false
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://autoknigge.de/impressum.html"))) } catch (e: Exception) {}
                    })
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val verName = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" } }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 0.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "logo") {
                    // Querlogo scrollt mit nach oben; Version klein im freien Platz oben rechts im Logo
                    Box(Modifier.fillMaxWidth().aspectRatio(1796f / 876f)) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.logo_quer),
                            contentDescription = "Planung – Grundrisse und Raumplanung",
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (verName.isNotEmpty()) Text(
                            verName.substringAfterLast('.').takeLast(3), color = androidx.compose.ui.graphics.Color(0xFFF2C94C), fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 34.dp)
                        )
                    }
                }
                item(key = "import") {
                    Row(
                        Modifier.fillMaxWidth().tile3d(1).clickable { onPhoto() }
                            .padding(start = 20.dp, end = 26.dp, top = 18.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text("Plan aus Foto / PDF importieren", color = tileInk(1), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (plans.isEmpty()) item(key = "leer") {
                    Text(
                        "Noch keine Pläne.\nTippe auf „Neuer Plan“ und füge Räume, Wände, Türen, Fenster und Möbel hinzu. Die Flächen in m² rechnet die App für dich aus.",
                        color = Muted, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
                    itemsIndexed(plans, key = { _, it -> it.id }) { ti, p ->
                        var m by remember { mutableStateOf(false) }
                        val ink = tileInk(ti); val ink2 = tileInk2(ti)
                        Row(
                            Modifier.fillMaxWidth().tile3d(ti).clickable { onOpen(p) }.padding(start = 20.dp, top = 14.dp, bottom = 22.dp, end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                val rooms = p.floors.sumOf { it.rooms.size }
                                Text(
                                    (if (rooms == 1) "1 Raum" else "$rooms Räume") + " · " + (if (p.floors.size == 1) "1 Geschoss" else "${p.floors.size} Geschosse") + " · " + fmtArea(p.roomArea) + " · " +
                                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.updated)),
                                    color = ink2, fontSize = 12.sp
                                )
                            }
                            Box {
                                IconButton(onClick = { m = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Mehr", tint = ink) }
                                DropdownMenu(expanded = m, onDismissRequest = { m = false }) {
                                    DropdownMenuItem(text = { Text("Umbenennen") }, onClick = { m = false; renameFor = p })
                                    DropdownMenuItem(text = { Text("Kopieren") }, onClick = { m = false; onCopy(p) })
                                    DropdownMenuItem(text = { Text("Löschen") }, onClick = { m = false; deleteFor = p })
                                }
                            }
                        }
                    }
                    item(key = "anzeige") { NativeAdCard() }
                }
            Row(Modifier.align(Alignment.BottomEnd).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.tile3d(0).clickable { newDlg = true }
                        .padding(start = 20.dp, end = 26.dp, top = 14.dp, bottom = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = tileInk(0))
                    Spacer(Modifier.width(10.dp))
                    Text("Neuer Plan", color = tileInk(0), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text(
            "Eine Idee von autoknigge.de",
            color = Muted, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().clickable {
                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://autoknigge.de"))) } catch (e: Exception) {}
            }.padding(vertical = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }

    if (newDlg) {
        var t by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newDlg = false },
            title = { Text("Neuer Plan") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true, label = { Text("Name, z. B. Erdgeschoss") }) },
            confirmButton = { TextButton(onClick = { newDlg = false; onCreate(t.trim().ifEmpty { "Neuer Plan" }) }) { Text("Anlegen") } },
            dismissButton = { TextButton(onClick = { newDlg = false }) { Text("Abbrechen") } }
        )
    }
    renameFor?.let { p ->
        var t by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renameFor = null },
            title = { Text("Plan umbenennen") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (t.isNotBlank()) onRename(p, t.trim()); renameFor = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { renameFor = null }) { Text("Abbrechen") } }
        )
    }
    deleteFor?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("Plan löschen?") },
            text = { Text("„" + p.name + "“ wird endgültig gelöscht.") },
            confirmButton = { TextButton(onClick = { onDelete(p); deleteFor = null }) { Text("Löschen") } },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("Abbrechen") } }
        )
    }
}
