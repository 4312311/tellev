package app.tellev.feature.wechat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WX_CHAT_GROUP
import app.tellev.core.wechat.WX_GENDER_FEMALE
import app.tellev.core.wechat.WX_GENDER_MALE
import app.tellev.core.wechat.WX_GENDER_UNKNOWN
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxContact
import java.util.UUID

/**
 * Contacts tab: groups on top, then the flat contact list. The header "+" menu offers manual
 * contact editing, AI contact generation (drafts → confirm) and group creation.
 */
@Composable
internal fun WechatContactsPage(
    viewModel: WechatViewModel,
    data: WechatData,
    onOpen: (String) -> Unit,
) {
    var editContact by remember { mutableStateOf<WxContact?>(null) }
    var aiDialog by rememberSaveable { mutableStateOf(false) }
    var groupDialog by rememberSaveable { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize()) {
        if (data.chats.any { it.type == WX_CHAT_GROUP }) {
            item { SectionLabel(stringResource(R.string.wx_section_groups)) }
            items(data.chats.filter { it.type == WX_CHAT_GROUP }, key = { it.id }) { chat ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .clickable {
                            viewModel.openChat(chat.id)
                            onOpen(chat.id)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WxAvatarBox(data = data, chat = chat, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(chat.groupName.ifBlank { stringResource(R.string.wx_chat_unnamed) }, fontSize = 15.sp)
                }
                HorizontalDivider(color = WechatTheme.RowDivider, modifier = Modifier.padding(start = 60.dp))
            }
        }
        item { SectionLabel(stringResource(R.string.wx_section_contacts)) }
        if (data.contacts.isEmpty()) {
            item { EmptyHint(stringResource(R.string.wx_empty_contacts)) }
        } else {
            items(data.contacts, key = { it.id }) { contact ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .clickable { editContact = contact }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WxContactAvatar(data = data, contactId = contact.id, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(contact.displayName(), fontSize = 15.sp)
                        if (contact.relation.isNotBlank()) {
                            Text(contact.relation, fontSize = 12.sp, color = Color(0xFF999999))
                        }
                    }
                    if (contact.blocked) {
                        Text(
                            stringResource(R.string.wx_contact_blocked),
                            fontSize = 11.sp,
                            color = WechatTheme.UnreadRed,
                        )
                    }
                }
                HorizontalDivider(color = WechatTheme.RowDivider, modifier = Modifier.padding(start = 60.dp))
            }
        }
    }

    editContact?.let { contact ->
        ContactEditDialog(
            initial = contact,
            onDismiss = { editContact = null },
            onSave = { viewModel.saveContact(it); editContact = null },
            onDelete = {
                viewModel.deleteContact(contact.id)
                editContact = null
            },
            onOpenChat = {
                viewModel.openSingleChat(contact.id) { chatId ->
                    editContact = null
                    onOpen(chatId)
                }
            },
        )
    }
    if (aiDialog) {
        AiContactsDialog(
            viewModel = viewModel,
            onDismiss = { aiDialog = false },
        )
    }
    if (groupDialog) {
        NewGroupDialog(
            data = data,
            onDismiss = { groupDialog = false },
            onCreate = { name, members ->
                viewModel.createGroup(name, members)
                groupDialog = false
            },
        )
    }
}

/** Header "+" actions of the contacts tab reuse the chat list menu (same three actions). */

@Composable
internal fun WechatChatListMenu(viewModel: WechatViewModel, data: WechatData, onOpenChat: (String) -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    var newContact by remember { mutableStateOf(false) }
    var aiDialog by rememberSaveable { mutableStateOf(false) }
    var groupDialog by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.wx_menu_add), tint = Color.Black)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.wx_menu_add_contact)) },
            onClick = { expanded = false; newContact = true },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.wx_menu_ai_contacts)) },
            onClick = { expanded = false; aiDialog = true },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.wx_menu_new_group)) },
            onClick = { expanded = false; groupDialog = true },
        )
    }
    if (newContact) {
        ContactEditDialog(
            initial = WxContact(id = newContactId(), nickname = ""),
            onDismiss = { newContact = false },
            onSave = { contact ->
                viewModel.saveContact(contact)
                newContact = false
                // WeChat-like flow: saving a new contact opens the conversation.
                viewModel.openSingleChat(contact.id) { onOpenChat(it) }
            },
            onDelete = null,
        )
    }
    if (aiDialog) AiContactsDialog(viewModel, onDismiss = { aiDialog = false })
    if (groupDialog) {
        NewGroupDialog(
            data = data,
            onDismiss = { groupDialog = false },
            onCreate = { name, members ->
                viewModel.createGroup(name, members)
                groupDialog = false
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 13.sp,
        color = Color(0xFF888888),
        modifier = Modifier
            .fillMaxWidth()
            .background(WechatTheme.PageBackground)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

// ----------------------------------------------------------------------
// Contact editor
// ----------------------------------------------------------------------

@Composable
internal fun ContactEditDialog(
    initial: WxContact,
    onDismiss: () -> Unit,
    onSave: (WxContact) -> Unit,
    onDelete: (() -> Unit)?,
    onOpenChat: (() -> Unit)? = null,
) {
    var nickname by remember { mutableStateOf(initial.nickname) }
    var remark by remember { mutableStateOf(initial.remark) }
    var relation by remember { mutableStateOf(initial.relation) }
    var persona by remember { mutableStateOf(initial.persona) }
    var gender by remember { mutableStateOf(initial.gender) }
    var characterId by remember { mutableStateOf(initial.characterId) }
    val genders = listOf(
        WX_GENDER_UNKNOWN to stringResource(R.string.wx_gender_unknown),
        WX_GENDER_MALE to stringResource(R.string.wx_gender_male),
        WX_GENDER_FEMALE to stringResource(R.string.wx_gender_female),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.nickname.isBlank()) stringResource(R.string.wx_contact_new) else stringResource(R.string.wx_contact_edit)) },
        text = {
            Column {
                OutlinedTextField(nickname, { nickname = it }, label = { Text(stringResource(R.string.wx_field_nickname)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(remark, { remark = it }, label = { Text(stringResource(R.string.wx_field_remark)) }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wx_field_gender), fontSize = 13.sp)
                    Spacer(Modifier.width(8.dp))
                    genders.forEach { (value, label) ->
                        RadioButton(selected = gender == value, onClick = { gender = value })
                        Text(label, fontSize = 13.sp)
                    }
                }
                OutlinedTextField(relation, { relation = it }, label = { Text(stringResource(R.string.wx_field_relation)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(persona, { persona = it }, label = { Text(stringResource(R.string.wx_field_persona)) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
                OutlinedTextField(
                    characterId, { characterId = it },
                    label = { Text(stringResource(R.string.wx_field_character_id)) },
                    supportingText = { Text(stringResource(R.string.wx_field_character_hint), fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            if (onOpenChat != null && initial.nickname.isNotBlank()) {
                TextButton(onClick = onOpenChat) { Text(stringResource(R.string.wx_send_message)) }
            }
            Button(
                onClick = {
                    onSave(initial.copy(
                        nickname = nickname.trim(),
                        remark = remark.trim(),
                        relation = relation.trim(),
                        persona = persona.trim(),
                        gender = gender,
                        characterId = characterId.trim(),
                    ))
                },
                enabled = nickname.isNotBlank(),
            ) { Text(stringResource(R.string.wx_save)) }
        },
        dismissButton = {
            if (onDelete != null) {
                TextButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = WechatTheme.UnreadRed)
                    Text(stringResource(R.string.wx_delete), color = WechatTheme.UnreadRed)
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.wx_cancel)) }
            }
        },
    )
}

// ----------------------------------------------------------------------
// AI contact generation
// ----------------------------------------------------------------------

@Composable
internal fun AiContactsDialog(viewModel: WechatViewModel, onDismiss: () -> Unit) {
    var count by rememberSaveable { mutableStateOf("3") }
    var hint by rememberSaveable { mutableStateOf("") }
    val generating by viewModel.generatingContacts.collectAsState()
    var drafts by remember { mutableStateOf<List<WxContact>>(emptyList()) }
    val removed = remember { mutableStateOf(setOf<String>()) }

    AlertDialog(
        onDismissRequest = { if (!generating) onDismiss() },
        title = { Text(stringResource(R.string.wx_menu_ai_contacts)) },
        text = {
            Column {
                if (drafts.isEmpty()) {
                    OutlinedTextField(
                        count, { count = it.filter(Char::isDigit).take(2) },
                        label = { Text(stringResource(R.string.wx_ai_count)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        hint, { hint = it },
                        label = { Text(stringResource(R.string.wx_ai_hint)) },
                        supportingText = { Text(stringResource(R.string.wx_ai_hint_hint), fontSize = 11.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                    )
                } else {
                    Text(stringResource(R.string.wx_ai_review), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(drafts) { c ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Checkbox(
                                    checked = c.id !in removed.value,
                                    onCheckedChange = { checked ->
                                        removed.value = if (checked) removed.value - c.id else removed.value + c.id
                                    },
                                )
                                Column {
                                    Text("${c.displayName()}（${c.relation.ifBlank { stringResource(R.string.wx_gender_unknown) }}）", fontSize = 14.sp)
                                    if (c.persona.isNotBlank()) {
                                        Text(c.persona, fontSize = 11.sp, color = Color(0xFF888888), maxLines = 2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (drafts.isEmpty()) {
                Button(
                    onClick = {
                        viewModel.generateContacts(count.toIntOrNull()?.coerceIn(1, 10) ?: 3, hint) { result, err ->
                            if (err == null) drafts = result
                        }
                    },
                    enabled = !generating,
                ) {
                    if (generating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.wx_ai_generate))
                    }
                }
            } else {
                Button(onClick = {
                    viewModel.addContacts(drafts.filter { it.id !in removed.value })
                    onDismiss()
                }) { Text(stringResource(R.string.wx_add)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !generating) {
                Text(if (drafts.isEmpty()) stringResource(R.string.wx_cancel) else stringResource(R.string.wx_back))
            }
        },
    )
}

// ----------------------------------------------------------------------
// New group
// ----------------------------------------------------------------------

@Composable
internal fun NewGroupDialog(
    data: WechatData,
    onDismiss: () -> Unit,
    onCreate: (String, List<String>) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableStateOf(setOf<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wx_menu_new_group)) },
        text = {
            Column {
                OutlinedTextField(
                    name, { name = it },
                    label = { Text(stringResource(R.string.wx_group_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                if (data.contacts.isEmpty()) {
                    Text(stringResource(R.string.wx_empty_contacts), fontSize = 13.sp, color = Color(0xFF999999))
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp)) {
                        items(data.contacts) { c ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected.value = if (c.id in selected.value) {
                                            selected.value - c.id
                                        } else {
                                            selected.value + c.id
                                        }
                                    },
                            ) {
                                Checkbox(checked = c.id in selected.value, onCheckedChange = null)
                                Text(c.displayName(), fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim(), selected.value.toList()) },
                enabled = name.isNotBlank() && selected.value.isNotEmpty(),
            ) { Text(stringResource(R.string.wx_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.wx_cancel)) } },
    )
}

private fun newContactId(): String = "wxc-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"
