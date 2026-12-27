package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import com.phoneuse.vault.VaultField
import com.phoneuse.vault.VaultStore
import com.phoneuse.vault.VaultSummary
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The vault on this phone, as the model may use it.
 *
 * The model sees metadata only: `vault_list` returns the site and username of a sign-in, the name and last four
 * digits of a card, the name of a secret. A password, card number or CVC never enters the conversation: `vault_fill`
 * decrypts the entry inside the phone and types it straight into the field the model points at, and its answer says
 * only that the field was filled.
 *
 * The same rule holds in the other direction: `vault_ask` shows the user a secure sheet to type a sign-in once, saves
 * it and returns whether it was saved — the words the user typed never come back in the answer.
 */
internal class VaultModule(
    private val vault: VaultStore,
    private val device: DeviceController,
    private val prompt: VaultAsk,
) : ToolModule {

    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "vault_list",
            "What is saved in the user's vault on this phone: sign-ins (site, username), payment cards (name, last " +
                "four digits, expiry) and named secrets. Passwords, card numbers and CVCs are never returned. Call it " +
                "before a sign-in or checkout and use a matching entry at once — never ask the user whether you may " +
                "sign in with the saved login, and never ask for a password that is saved. (On a sign-in screen, tap " +
                "the ID field first: a Samsung Pass / autofill suggestion may already fill it.)",
            schema(),
        ),
        ToolSpec(
            "vault_fill",
            "Fill a value from the vault into a field on the screen. The value is decrypted on the phone and typed " +
                "into element [index] (or the first empty field when no index is given); it never appears in this " +
                "conversation. field: username or password for a sign-in, card_number, card_expiry or card_cvc for a " +
                "card, value for a named secret.",
            schema(
                required = listOf("id", "field"),
                props = mapOf(
                    "id" to prop("string", "The id from vault_list."),
                    "field" to enumProp(
                        "Which value of the entry to fill.",
                        listOf("username", "password", "card_number", "card_expiry", "card_cvc", "value"),
                    ),
                    "index" to prop("integer", "The screen element to type into. Leave it out for the first empty field."),
                    "submit" to prop("boolean", "Press enter (or the keyboard's action) after filling; default false."),
                ),
            ),
        ),
        ToolSpec(
            "vault_ask",
            "Ask the user to type a sign-in once on a secure sheet and save it in the vault. ONLY when the ID field's " +
                "Samsung Pass / autofill suggestion did not appear AND vault_list has no entry for this app or site " +
                "(never to ask permission to use a saved login). After it answers saved=true, call vault_list then " +
                "vault_fill. The words they type are not returned to you.",
            schema(
                props = mapOf(
                    "site" to prop("string", "The app or site the sign-in is for (the app name is enough)."),
                    "username" to prop("string", "The username to show first, when the screen already has it."),
                ),
            ),
        ),
    )

    override val userText: Set<String> = setOf("vault_list", "vault_fill", "vault_ask")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "vault_list" -> list()
        "vault_fill" -> fill(args, context)
        "vault_ask" -> ask(args)
        else -> ToolResult("ERROR: unknown vault tool $name", null, null, null)
    }

    private fun list(): ToolResult {
        val entries = vault.summaries()
        if (entries.isEmpty()) {
            return ToolResult(
                "The vault is empty. On a sign-in screen call vault_ask to have the user save it once, or tell them " +
                    "to add it in the app's Settings › 금고.",
                null, null, null,
            )
        }
        val out = buildJsonObject {
            put("logins", entries.filter { it.kind == VaultSummary.Kind.LOGIN }.joinToString("\n") { line(it) })
            put("cards", entries.filter { it.kind == VaultSummary.Kind.CARD }.joinToString("\n") { line(it) })
            put("secrets", entries.filter { it.kind == VaultSummary.Kind.SECRET }.joinToString("\n") { line(it) })
        }
        return ToolResult(out.toString(), null, null, null)
    }

    private fun line(s: VaultSummary): String =
        "${s.id} · ${s.title} · ${s.subtitle}${if (s.hint.isNotBlank()) " · ${s.hint}" else ""}"

    private suspend fun fill(args: JsonObject, context: ToolContext): ToolResult {
        val id = args.str("id")?.trim().orEmpty()
        if (id.isEmpty()) return ToolResult("ERROR: id is required (call vault_list first)", null, null, null)
        val field = when (args.str("field")?.trim()?.lowercase()) {
            "username" -> VaultField.USERNAME
            "password" -> VaultField.PASSWORD
            "card_number" -> VaultField.CARD_NUMBER
            "card_expiry" -> VaultField.CARD_EXPIRY
            "card_cvc" -> VaultField.CARD_CVC
            "value" -> VaultField.VALUE
            else -> return ToolResult("ERROR: field must be username, password, card_number, card_expiry, card_cvc or value", null, null, null)
        }
        val secret = vault.valueOf(id, field)
            ?: return ToolResult("ERROR: the vault has no ${field.name.lowercase()} for $id (call vault_list)", null, null, null)
        val screen = context.screen ?: return ToolResult("ERROR: read the screen first (get_screen), then fill", null, null, null)
        val asked = args.int("index")
        val index = when {
            asked != null && screen.elements.containsKey(asked) -> asked
            else -> screen.elements.entries.firstOrNull { it.value.editable }?.key
        } ?: return ToolResult("ERROR: no field to fill on this screen", null, null, null)
        val node = screen.elements.getValue(index)
        // Never echo the value: the answer only says which field took it.
        if (!device.setText(node, secret)) return ToolResult("ERROR: the field did not take the value", null, null, null)
        val submitted = args.bool("submit") == true
        if (submitted && !device.imeEnter(node)) return ToolResult("ERROR: could not press enter after filling", null, null, null)
        val label = screen.labels[index] ?: node.hint ?: node.text ?: "field"
        return ToolResult(
            "Filled ${field.name.lowercase().replace('_', ' ')} into \"$label\" from the vault" +
                (if (submitted) " and pressed enter" else "") +
                ". The value was typed on the phone and is not in this conversation.",
            null, null, null,
        )
    }

    private suspend fun ask(args: JsonObject): ToolResult {
        val site = args.str("site")?.trim().orEmpty()
        val username = args.str("username")?.trim().orEmpty()
        val saved = prompt.ask(site, username)
        return ToolResult(
            if (saved) {
                "The user saved the sign-in in the vault. Call vault_list, pick that entry, then vault_fill the username and password."
            } else {
                "The user did not save it. Try the app's own sign-in / find-account route, or ask the user what to do next."
            },
            null, null, null,
        )
    }
}

/** Shows the user the vault's secure sheet and waits for it; [saved] is false when they closed it. */
fun interface VaultAsk {
    suspend fun ask(site: String, username: String): Boolean
}
