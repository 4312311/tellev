package app.tellev.feature.wechat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
 * Contacts tab: search bar, two feature entries, then group and contact sections in
 * white cell groups with hairline dividers. The header "+" menu offers the same flows.
 */
@Composable
internal fun WechatContactsPage(
    viewModel: WechatViewModel,
    data: WechatData,
    onOpen: (String) -> Unit,
) {
    var editContact by remember { mutableStateOf<WxContact?>(null) }
    var groupDialog by rememberSaveable { mutableStateOf(false) }
    var newContact by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val groups = data.chats.filter { it.type == WX_CHAT_GROUP }
    val contacts = data.contacts
        .filter { query.isBlank() || it.displayName().contains(query.trim(), ignoreCase = true) }

    LazyColumn(Modifier.fillMaxSize().background(Wx.bg0)) {
        item(key = "search") {
            WxSearchBar(query, { query = it }, placeholder = stringResource(R.string.wx_search))
        }
        item(key = "entries") {
            WxCellsGroup {
                WxCell(
                    title = stringResource(R.string.wx_menu_add_contact),
                    onClick = { newContact = true },
                    leading = { WxIconChip(WxIcAddFriends, Wx.orange) },
                    showDivider = true,
                )
                WxCell(
                    title = stringResource(R.string.wx_menu_new_group),
                    onClick = { groupDialog = true },
                    leading = { WxIconChip(WxIcGroup, Wx.green) },
                    showDivider = false,
                )
            }
        }
        if (groups.isNotEmpty()) {
            item(key = "groups-title") { WxSectionTitle(stringResource(R.string.wx_section_groups)) }
            item(key = "groups") {
                WxCellsGroup {
                    groups.forEachIndexed { index, chat ->
                        WxCell(
                            title = chat.groupName.ifBlank { stringResource(R.string.wx_chat_unnamed) },
                            onClick = {
                                viewModel.openChat(chat.id)
                                onOpen(chat.id)
                            },
                            leading = { WxAvatarBox(data = data, chat = chat, size = 40.dp) },
                            showDivider = index != groups.lastIndex,
                            dividerInset = 16.dp + 40.dp + 12.dp,
                        )
                    }
                }
            }
        }
        item(key = "contacts-title") { WxSectionTitle(stringResource(R.string.wx_section_contacts)) }
        if (contacts.isEmpty()) {
            item(key = "contacts-empty") { EmptyHint(stringResource(R.string.wx_empty_contacts)) }
        } else {
            item(key = "contacts") {
                WxCellsGroup {
                    contacts.forEachIndexed { index, contact ->
                        WxCell(
                            title = contact.displayName(),
                            desc = contact.relation.ifBlank { null },
                            onClick = { editContact = contact },
                            leading = { WxContactAvatar(data = data, contactId = contact.id, size = 40.dp) },
                            trailing = if (contact.blocked) {
                                {
                                    Text(
                                        stringResource(R.string.wx_contact_blocked),
                                        fontSize = 11.sp,
                                        color = Wx.red,
                                    )
                                }
                            } else null,
                            showDivider = index != contacts.lastIndex,
                            dividerInset = 16.dp + 40.dp + 12.dp,
                        )
                    }
                }
            }
        }
    }

    if (newContact) {
        ContactEditDialog(
            initial = WxContact(id = newContactId(), nickname = ""),
            onDismiss = { newContact = false },
            onSave = { contact ->
                viewModel.saveContact(contact)
                newContact = false
                // WeChat-like flow: saving a new contact opens the conversation.
                viewModel.openSingleChat(contact.id) { onOpen(it) }
            },
            onDelete = null,
        )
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

/** Header "+" actions of the contacts tab reuse the chat list menu (same flows). */

@Composable
internal fun WechatChatListMenu(viewModel: WechatViewModel, data: WechatData, onOpenChat: (String) -> Unit = {}) {
    var expanded by remember { mutableStateOf(false) }
    var newContact by remember { mutableStateOf(false) }
    var groupDialog by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        WxIcon(WxIcAdd, contentDescription = stringResource(R.string.wx_menu_add), tint = Wx.fg0)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.wx_menu_add_contact)) },
            onClick = { expanded = false; newContact = true },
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
    WxDialog(
        onDismiss = onDismiss,
        title = if (initial.nickname.isBlank()) stringResource(R.string.wx_contact_new) else stringResource(R.string.wx_contact_edit),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                WxTextField(nickname, { nickname = it }, placeholder = stringResource(R.string.wx_field_nickname), singleLine = true)
                WxTextField(remark, { remark = it }, placeholder = stringResource(R.string.wx_field_remark), singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.wx_field_gender), fontSize = 14.sp, color = Wx.fg1)
                    Spacer(Modifier.width(8.dp))
                    genders.forEach { (value, label) ->
                        RadioButton(selected = gender == value, onClick = { gender = value })
                        Text(label, fontSize = 13.sp, color = Wx.fg0)
                    }
                }
                WxTextField(relation, { relation = it }, placeholder = stringResource(R.string.wx_field_relation), singleLine = true)
                WxTextField(persona, { persona = it }, placeholder = stringResource(R.string.wx_field_persona), minLines = 2, maxLines = 4)
                WxTextField(characterId, { characterId = it }, placeholder = stringResource(R.string.wx_field_character_id), singleLine = true)
                Text(
                    stringResource(R.string.wx_field_character_hint),
                    fontSize = 11.sp,
                    color = Wx.fg2,
                )
                if (onOpenChat != null && initial.nickname.isNotBlank()) {
                    WxTextButton(stringResource(R.string.wx_send_message), onOpenChat)
                }
            }
        },
        confirmText = stringResource(R.string.wx_save),
        onConfirm = {
            onSave(initial.copy(
                nickname = nickname.trim(),
                remark = remark.trim(),
                relation = relation.trim(),
                persona = persona.trim(),
                gender = gender,
                characterId = characterId.trim(),
            ))
        },
        dismissText = if (onDelete != null) stringResource(R.string.wx_delete) else stringResource(R.string.wx_cancel),
        onDismissConfirm = onDelete,
        destructive = onDelete != null,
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
    WxDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.wx_menu_new_group),
        content = {
            Column {
                WxTextField(
                    name, { name = it },
                    placeholder = stringResource(R.string.wx_group_name),
                    singleLine = true,
                )
                Spacer(Modifier.height(6.dp))
                if (data.contacts.isEmpty()) {
                    Text(stringResource(R.string.wx_empty_contacts), fontSize = 13.sp, color = Wx.fg1)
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
                                Text(c.displayName(), fontSize = 14.sp, color = Wx.fg0)
                            }
                        }
                    }
                }
            }
        },
        confirmText = stringResource(R.string.wx_create),
        onConfirm = { onCreate(name.trim(), selected.value.toList()) },
        dismissText = stringResource(R.string.wx_cancel),
    )
}

private fun newContactId(): String = "wxc-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"
