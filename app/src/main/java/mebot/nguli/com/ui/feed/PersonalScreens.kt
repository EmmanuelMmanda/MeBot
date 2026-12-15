package mebot.nguli.com.ui.feed

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import mebot.nguli.com.BuildConfig
import mebot.nguli.com.R
import mebot.nguli.com.core.*
import mebot.nguli.com.feed.FeedUiState
import mebot.nguli.com.feed.FeedViewModel
import mebot.nguli.com.feed.FeedJson
import mebot.nguli.com.ui.*
import kotlinx.serialization.encodeToString
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

@Composable
private fun PreferenceHeading(label: Int) {
    Text(stringResource(label).uppercase(), Modifier.semantics { heading() },
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Same rhythm as navigation rows; edits stay in place and use the existing draft. */
@Composable
private fun PreferenceField(icon: ImageVector, label: String, value: String, tag: String, enabled: Boolean,
    message: String? = null, update: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val accent = when {
        message != null -> colors.error
        focused -> colors.primary
        else -> colors.outlineVariant
    }
    BasicTextField(value, update, singleLine = true, enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(tag).onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label; if (message != null) error(message) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurfaceVariant),
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(23.dp), tint = if (enabled) colors.primary else colors.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(label, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                        field()
                        if (message != null) Text(message, style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                    if (enabled) Icon(Icons.Outlined.Edit, null, Modifier.size(17.dp),
                        tint = if (focused) colors.primary else colors.onSurfaceVariant)
                }
                HorizontalDivider(color = accent, thickness = if (focused) 2.dp else 1.dp)
            }
        })
}

@Composable
fun YouScreen(ui: FeedUiState, onContext: () -> Unit, onConnect: () -> Unit, onDelivery: () -> Unit, onSettings: () -> Unit, onData: () -> Unit, onSoftwareUpdates: (() -> Unit)? = null, onAppLock: () -> Unit = {}, onStarred: () -> Unit = {}, onInterests: (() -> Unit)? = null) {
    val state = ui.state ?: return
    ScreenContainer {
        ScreenTitle(stringResource(R.string.feed_you_title))
        PreferenceHeading(R.string.reading_preferences_label)
        Column {
            FeedSettingsRow(Icons.Outlined.PersonOutline, stringResource(R.string.preferences_title_083),
                listOf(state.name, state.region).filter(String::isNotBlank).joinToString(" · ")
                    .ifBlank { stringResource(R.string.preferences_body_083) }, onContext, testTag = "you-context")
            onInterests?.let { FeedSettingsRow(Icons.AutoMirrored.Outlined.MenuBook, stringResource(R.string.personal_interests_edit_099),
                stringResource(R.string.personal_interests_edit_body_099), it, testTag = "you-personal-interests") }
            FeedSettingsRow(Icons.Outlined.StarOutline, stringResource(R.string.starred_settings_092), stringResource(R.string.starred_summary_092), onClick = onStarred)
        }
        PreferenceHeading(R.string.app_preferences_label)
        Column {
            FeedSettingsRow(Icons.Outlined.ChatBubbleOutline, stringResource(R.string.feed_connection),
                if (ui.connected && state.connection.mode == "chatgpt") stringResource(R.string.chatgpt_using_plan)
                else if (ui.connected) "${stringResource(R.string.feed_connected)} · ${state.connection.model}" else stringResource(R.string.feed_not_connected), onConnect)
            FeedSettingsRow(Icons.Outlined.NotificationsNone, stringResource(R.string.feed_delivery),
                if (state.backgroundEnabled || state.notifications) stringResource(R.string.feed_delivery_on, state.refreshHours) else stringResource(R.string.feed_delivery_off), onDelivery)
            onSoftwareUpdates?.let { FeedSettingsRow(Icons.Outlined.SystemUpdate, stringResource(R.string.software_updates), stringResource(R.string.update_card_body), it) }
            FeedSettingsRow(Icons.Outlined.Palette, stringResource(R.string.personalization_092), stringResource(R.string.personalization_summary_092), onClick = onSettings)
        }
        PreferenceHeading(R.string.privacy_preferences_label)
        Column {
            FeedSettingsRow(Icons.Outlined.Lock, stringResource(R.string.app_lock_title), onClick = onAppLock, testTag = "you-app-lock")
            FeedSettingsRow(Icons.Outlined.FolderOpen, stringResource(R.string.feed_data), stringResource(R.string.settings_data_summary_091), onClick = onData)
        }
        Text(stringResource(R.string.feed_about, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
fun ContextScreen(ui: FeedUiState, vm: FeedViewModel, onImportContext: () -> Unit = {},
    importRefreshRequest: Int = 0, onImportRefreshConsumed: (Int) -> Unit = {},
    revealImportedNotesRequest: Int = 0, onNotesRevealConsumed: (Int) -> Unit = {},
    setup099Stage: String? = null, onStartSetupFeed: (() -> Unit)? = null,
    onInterests: ((String?) -> Unit)? = null, interestsReturn: Int = 0,
    onInterestsReturnConsumed: (Int) -> Unit = {}, onDone: () -> Unit) {
    val state = ui.state ?: return
    var name by rememberSaveable(state.name) { mutableStateOf(state.name) }
    var region by rememberSaveable(state.region) { mutableStateOf(state.region) }
    var timezone by rememberSaveable(state.timezone) { mutableStateOf(state.timezone) }
    val remoteContextDraftJson = remember(state.context, state.modules) {
        FeedJson.encodeToString(PersonalProfile085.draft(state.context,
            state.modules.filter { it.enabled && it.kind != "weather" }.map { it.kind }.toSet()))
    }
    var entriesJson by rememberSaveable {
        mutableStateOf(remoteContextDraftJson)
    }
    val entries = remember(entriesJson) { FeedJson.decodeFromString<List<ContextEntry>>(entriesJson) }
    // SaveableStateHolder can restore this page's local draft after an import while its input
    // changed off-screen. Reconcile against persisted snapshots, but don't overwrite a draft
    // while the repository state itself is unchanged.
    val persistedContext = remember(state.context) { contextSnapshotFingerprint(FeedJson.encodeToString(state.context)) }
    var savedContextJson by rememberSaveable { mutableStateOf(remoteContextDraftJson) }
    var savedName by rememberSaveable { mutableStateOf(state.name) }
    var savedRegion by rememberSaveable { mutableStateOf(state.region) }
    var savedTimezone by rememberSaveable { mutableStateOf(state.timezone) }
    var savedContext by rememberSaveable { mutableStateOf(persistedContext) }
    val primaryId = PersonalProfile085.primary(entries)?.id ?: PersonalProfile085.PROFILE_ID
    var localError by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var desiredContextJson by rememberSaveable { mutableStateOf<String?>(null) }
    var scopeEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    var interestHandoffText by rememberSaveable { mutableStateOf<String?>(null) }
    var interestHandoffPending by rememberSaveable { mutableStateOf(false) }
    val timezoneInvalid = timezone.isNotBlank() && runCatching { ZoneId.of(timezone.trim()) }.isFailure
    val canEdit = !ui.contextSaving && !ui.importWorking
    val documents = mebot.nguli.com.documents.LocalDocumentActions.current
    LaunchedEffect(state.name, state.region, state.timezone, persistedContext, remoteContextDraftJson, importRefreshRequest, interestsReturn) {
        val importedSuccessfully = importRefreshRequest > 0
        if (importedSuccessfully || savedName != state.name) { name = state.name; savedName = state.name }
        if (importedSuccessfully || savedRegion != state.region) { region = state.region; savedRegion = state.region }
        if (importedSuccessfully || savedTimezone != state.timezone) { timezone = state.timezone; savedTimezone = state.timezone }
        if (importedSuccessfully) {
            // A reviewed import deliberately replaces the previous local context draft.
            entriesJson = remoteContextDraftJson
            savedContextJson = remoteContextDraftJson
            savedContext = persistedContext
            interestHandoffPending = false
            interestHandoffText = null
        } else if (savedContext != persistedContext) {
            val base = runCatching { FeedJson.decodeFromString<List<ContextEntry>>(savedContextJson) }.getOrDefault(emptyList())
            val remote = runCatching { FeedJson.decodeFromString<List<ContextEntry>>(remoteContextDraftJson) }.getOrDefault(emptyList())
            val adoptHandedOffInterest = interestHandoffPending && interestHandoffText != null &&
                entries.firstOrNull { it.id == PERSONAL_INTEREST_NOTE_ID }?.text == interestHandoffText
            val merged = mergeContextDraft099(base, entries, remote, interestHandoffText, adoptHandedOffInterest)
            entriesJson = FeedJson.encodeToString(merged)
            savedContextJson = remoteContextDraftJson
            savedContext = persistedContext
        }
        if (importedSuccessfully) {
            localError = false
            pending = false
            desiredContextJson = null
            scopeEntryId = null
            onImportRefreshConsumed(importRefreshRequest)
        }
        if (interestsReturn > 0) {
            // PersonalInterests099Screen returns only after its token/revision is durably saved
            // and visible through FeedUiState. This one-shot marker lets us adopt that note while
            // preserving unrelated unsaved profile/note edits in this screen's saved draft.
            interestHandoffPending = false
            interestHandoffText = null
            onInterestsReturnConsumed(interestsReturn)
        }
    }
    LaunchedEffect(state.name, state.region, state.timezone, state.context, pending, ui.contextSaving, importRefreshRequest) {
        if (importRefreshRequest > 0) {
            pending = false
            desiredContextJson = null
            return@LaunchedEffect
        }
        val desired = desiredContextJson?.let { FeedJson.decodeFromString<List<ContextEntry>>(it) }
        val saved = state.name == name.trim() && state.region == region.trim() && state.timezone == timezone.trim() && state.context == desired
        if (pending && !ui.contextSaving) {
            pending = false; desiredContextJson = null
            if (saved) onDone()
            // Otherwise the restored draft outlived its saving ViewModel.
            // Keep it editable without claiming an unmatched save succeeded.
        }
    }
    LaunchedEffect(ui.error) { if (ui.error != null) pending = false }
    // Back from a new import returns to profile settings, not the previous import's private notes.
    // Keep the existing draft and preserve the reading position across unrelated recreation.
    var returningFromImport by rememberSaveable { mutableStateOf(false) }
    val profileHeading = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        if (returningFromImport && importRefreshRequest == 0 && revealImportedNotesRequest == 0) {
            profileHeading.bringIntoView()
        }
        returningFromImport = false
    }
    ScreenContainer(Modifier.testTag("context-screen")) {
        Box(Modifier.bringIntoViewRequester(profileHeading)) {
            ScreenTitle(stringResource(R.string.preferences_title_083), stringResource(R.string.preferences_body_083))
        }
        ImportFeedback(ui)
        if (setup099Stage == Setup099Stage.START_FEED && onStartSetupFeed != null) {
            Setup099NextFeedAction(Setup099Logic.hasConfirmedContext(state.context), onStartSetupFeed,
                errorCode = ui.error, onDismissError = vm::clearMessage)
        }
        PreferenceHeading(R.string.reading_preferences_label)
        onInterests?.let { openTopics ->
            val localInterest = entries.firstOrNull { it.id == PERSONAL_INTEREST_NOTE_ID }
            val baselineInterest = runCatching { FeedJson.decodeFromString<List<ContextEntry>>(savedContextJson) }
                .getOrDefault(emptyList()).firstOrNull { it.id == PERSONAL_INTEREST_NOTE_ID }
            val handoff = localInterest?.text ?: if (baselineInterest != null) "" else null
            FeedSettingsRow(Icons.AutoMirrored.Outlined.MenuBook, stringResource(R.string.personal_interests_edit_099),
                stringResource(R.string.personal_interests_edit_body_099), onClick = {
                    interestHandoffText = handoff
                    interestHandoffPending = handoff != null
                    openTopics(handoff)
                }, enabled = canEdit && !pending, testTag = "context-personal-interests")
        }
        Column {
            PreferenceField(Icons.Outlined.LocationOn, stringResource(R.string.feed_region), region, "context-region", canEdit) {
                region = it.take(100)
            }
            PreferenceField(Icons.Outlined.Schedule, stringResource(R.string.feed_timezone), timezone, "context-timezone", canEdit,
                message = if (timezoneInvalid) stringResource(R.string.profile_timezone_invalid_085) else null) {
                timezone = it.take(80); localError = false
            }
        }
        PreferenceHeading(R.string.personal_details_label)
        FeedSettingsRow(Icons.Outlined.FileUpload, stringResource(R.string.context_import_title_092),
            stringResource(R.string.context_import_entry_092), onClick = {
                returningFromImport = true
                onImportContext()
            },
            enabled = canEdit && !pending, testTag = "context-import-entry")
        PreferenceField(Icons.Outlined.PersonOutline, stringResource(R.string.feed_name), name, "context-name", canEdit) {
            name = it.take(80)
        }
        val primary = entries.find { it.id == primaryId }
        val legacy = entries.filterNot { it.id == primaryId }
        val firstNoteId = legacy.firstOrNull { it.text.isNotBlank() }?.id
        val notesRequester = remember { BringIntoViewRequester() }
        LaunchedEffect(revealImportedNotesRequest, firstNoteId, savedContext == persistedContext, importRefreshRequest) {
            if (revealImportedNotesRequest > 0 && importRefreshRequest == 0 && firstNoteId != null && savedContext == persistedContext) {
                notesRequester.bringIntoView()
                onNotesRevealConsumed(revealImportedNotesRequest)
            }
        }
        if (primary != null) {
            PersonalProfileEditor085(primary.text, canEdit, { text ->
                entriesJson = FeedJson.encodeToString(entries.map { if (it.id == primaryId) it.copy(text = text) else it })
                localError = false
            })
            Text(stringResource(R.string.profile_global_use_085), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("context-global-use"))
        }
        val saveDetails: @Composable (String) -> Unit = { tag ->
        Button(onClick = {
            val now = System.currentTimeMillis()
            val updated = entries.filter { it.text.isNotBlank() }.map { entry ->
                val text = entry.text.trim()
                if (entry.id == primaryId) entry.copy(text = text, global = true, category = "profile", scopes = emptySet(), confirmed = true, updatedAtMillis = now)
                else if (state.context.find { it.id == entry.id } == entry) entry else entry.copy(text = text, confirmed = true, updatedAtMillis = now)
            }
            localError = entries.find { it.id == primaryId }?.let { !PersonalProfile085.valid(it.text) } == true || updated.size > 80 || updated.any { it.text.length > 1000 || '\u0000' in it.text } || timezoneInvalid
            if (!localError) {
                desiredContextJson = FeedJson.encodeToString(updated); pending = true
                vm.clearMessage()
                vm.saveContext(name.trim(), region.trim(), timezone.trim(), updated)
            }
        }, enabled = canEdit && entries.none { it.text.length > 1000 || '\u0000' in it.text } && entries.find { it.id == primaryId }?.let { PersonalProfile085.valid(it.text) } != false, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag(tag), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.profile_save_085)) }
        }
        saveDetails("context-save")
        if (localError) Text(stringResource(R.string.feed_context_invalid), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (ui.importPreview == null) ui.error?.let { FeedStatus(it) }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().then(if (firstNoteId == null) Modifier.bringIntoViewRequester(notesRequester) else Modifier),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.profile_notes_title_085), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                entriesJson = FeedJson.encodeToString(entries + ContextEntry(text = "", scopes = emptySet(), confirmed = false))
            }, enabled = canEdit && entries.size < 80, modifier = Modifier.testTag("context-add")) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.profile_note_add_085))
            }
        }
        Text(stringResource(R.string.profile_notes_body_085), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (legacy.isEmpty()) Text(stringResource(R.string.profile_notes_empty_085), style = MaterialTheme.typography.bodySmall)
        legacy.forEach { entry ->
            key(entry.id) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(12.dp)
                    .then(if (entry.id == firstNoteId) Modifier.bringIntoViewRequester(notesRequester) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(entry.text, { text ->
                        entriesJson = FeedJson.encodeToString(entries.map { if (it.id == entry.id) it.copy(text = text) else it })
                        localError = false
                    }, isError = entry.text.length > 1000 || '\u0000' in entry.text,
                        supportingText = { if (entry.text.length > 1000 || '\u0000' in entry.text) Text(stringResource(R.string.profile_note_limit_085)) }, label = { Text(stringResource(preferencePromptTitle083(entry.category))) },
                        placeholder = { Text(stringResource(preferencePromptHint083(entry.category))) }, minLines = 2, maxLines = 6,
                        modifier = Modifier.fillMaxWidth().testTag("context-edit-${entry.id}"),
                        shape = RoundedCornerShape(18.dp), enabled = canEdit)
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val scopeNames = entry.scopes.sorted().map { stringResource(moduleNameResource(it)) }.joinToString(", ")
                        Text(if (scopeNames.isEmpty()) stringResource(R.string.feed_context_unshared) else stringResource(R.string.feed_context_used_by, scopeNames),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { entriesJson = FeedJson.encodeToString(entries.filterNot { it.id == entry.id }); localError = false }, enabled = canEdit,
                            modifier = Modifier.testTag("context-remove-${entry.id}")) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.feed_context_remove), Modifier.size(20.dp))
                        }
                    }
                    TextButton(onClick = { scopeEntryId = entry.id }, enabled = canEdit,
                        modifier = Modifier.testTag("context-scopes-" + entry.id)) {
                        Icon(Icons.Outlined.Tune, null, Modifier.size(17.dp)); Spacer(Modifier.width(7.dp))
                        Text(stringResource(R.string.edition_context_choose), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        saveDetails("context-save-bottom")
        OutlinedButton(onClick = { documents.exportContext() }, enabled = canEdit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("context-export")) { Text(stringResource(R.string.feed_context_export)) }

    }
    val scopeEntry = entries.find { it.id == scopeEntryId }
    if (scopeEntry != null) AlertDialog(onDismissRequest = { scopeEntryId = null },
        title = { Text(stringResource(R.string.edition_context_choose)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.edition_context_choose_body), style = MaterialTheme.typography.bodyMedium)
                Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
                    ModuleCatalog.kinds.filter { it != "weather" }.forEach { kind ->
                        val selected = kind in scopeEntry.scopes
                        Surface(onClick = {
                            entriesJson = FeedJson.encodeToString(entries.map { entry ->
                                if (entry.id == scopeEntry.id) entry.copy(scopes = if (selected) entry.scopes - kind else entry.scopes + kind) else entry
                            })
                        }, modifier = Modifier.testTag("context-scope-${scopeEntry.id}-$kind"), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                                Text(stringResource(moduleNameResource(kind)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { mebot.nguli.com.security.ProtectedWindowRegistration(); TextButton(onClick = { scopeEntryId = null }) { Text(stringResource(R.string.done)) } })
    FeedImportReview(ui, vm::confirmImport, vm::cancelImport)
}

private fun contextSnapshotFingerprint(serialized: String): String = MessageDigest.getInstance("SHA-256")
    .digest(serialized.toByteArray(Charsets.UTF_8)).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

private const val PERSONAL_INTEREST_NOTE_ID = "onboarding-interests"

/** Remote context updates replace untouched local draft entries while retaining local edits/deletions. */
internal fun mergeContextDraft099(
    base: List<ContextEntry>,
    local: List<ContextEntry>,
    remote: List<ContextEntry>,
    handedOffInterestText: String?,
    adoptHandedOffInterest: Boolean,
): List<ContextEntry> {
    val baseById = base.associateBy { it.id }
    val localById = local.associateBy { it.id }
    val remoteById = remote.associateBy { it.id }
    val orderedIds = (remote.map { it.id } + local.map { it.id } + base.map { it.id }).distinct()
    return orderedIds.mapNotNull { id ->
        val previous = baseById[id]
        val draft = localById[id]
        val durable = remoteById[id]
        val handedOff = id == PERSONAL_INTEREST_NOTE_ID && adoptHandedOffInterest &&
            handedOffInterestText != null && draft?.text == handedOffInterestText && durable != previous
        when {
            handedOff -> durable
            draft == previous -> durable
            else -> draft
        }
    }
}

@Composable
fun DeliveryScreen(ui: FeedUiState, vm: FeedViewModel, onDone: () -> Unit, onConnection: (() -> Unit)? = null) =
    DeliveryPreferencesScreen(ui, vm, onDone, onConnection)

@Composable
fun FeedDataScreen(ui: FeedUiState, vm: FeedViewModel, onLocalData: () -> Unit) {
    val documents = mebot.nguli.com.documents.LocalDocumentActions.current
    FeedDataContent(ui,
        onExport = { documents.exportFeedBackup() },
        onImport = { documents.importFeedBackup() },
        onRestoreHidden = vm::restoreHidden, onLocalData = onLocalData,
        onHistoryChanged = vm::setReadingHistory, onClearHistory = vm::clearReadingHistory,
        onDismissError = vm::clearMessage, onConfirmImport = { documents.invalidatePending(); vm.confirmImport() }, onCancelImport = vm::cancelImport, onResetFeedback=vm::resetRelevanceFeedback)
}
