package com.phoneuse.agent

import com.phoneuse.cards.FileCard
import com.phoneuse.files.DocFormat
import com.phoneuse.files.DocumentFiles
import com.phoneuse.files.DocumentStore
import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonObject

/**
 * The document tools: writing a .docx/.pdf/.txt/.md/.csv the user gets as a file card in the chat (one tap to open
 * or share), reading one back, and listing the ones already made. The files live in the app's own folder
 * ([DocumentFiles]), so no storage permission is needed.
 */
internal class DocumentModule(private val documents: DocumentStore?) : ToolModule {
    override val specs: List<ToolSpec> get() = SPECS

    override val offered: Set<String> get() = if (documents == null) emptySet() else specs.mapTo(HashSet()) { it.name }

    /** Writing and listing are the model's own work; reading a document's text is text the user did not write. */
    override val userText: Set<String> get() = setOf("create_document", "list_documents")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        val store = documents ?: return fail("documents are not available in this build")
        return when (name) {
            "create_document" -> create(store, args)
            "read_document" -> read(store, args)
            "list_documents" -> ok(store.list())
            else -> fail("unknown tool $name")
        }
    }

    private fun create(store: DocumentStore, args: JsonObject): ToolResult {
        val format = DocFormat.parse(args.str("format")) ?: return fail("format must be one of ${DocFormat.ALL}")
        val content = args.requireStr("content")
        val title = args.str("title")
        val made = store.create(format, args.str("name"), title, content, args.bool("overwrite") == true)
        return when (made) {
            is DocumentStore.Created.Failed -> fail(made.message)
            is DocumentStore.Created.Ok -> ToolResult(
                "OK: ${made.name} (${DocumentFiles.sizeText(made.size)}) is in the app's document folder and the chat " +
                    "shows it as a file card the user taps to open or share. Say in one or two sentences what is in it; " +
                    "do not write the document's text again in the reply.",
                null, null, null,
                card = FileCard(name = made.name, size = made.size, mime = made.format.mime),
            )
        }
    }

    private fun read(store: DocumentStore, args: JsonObject): ToolResult {
        val wanted = args.requireStr("path")
        return when (val read = store.read(wanted)) {
            is DocumentStore.Read.Failed -> fail(read.message)
            is DocumentStore.Read.Text -> ok(
                "# ${read.name}\n${read.text}" + if (read.truncated) "\n… (truncated)" else "",
            )
        }
    }

    private fun ok(output: String) = ToolResult(output, null, null, null)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    private companion object {
        private val filePath = prop("string", "The document's file name, as list_documents shows it (or a path ending in it).")

        val SPECS: List<ToolSpec> = listOf(
            ToolSpec(
                "create_document",
                "Make a document for the user and show it in the chat as a file card they tap to open or share: " +
                    "format docx (Word), pdf, txt, md or csv. Write the content as Markdown-lite and the app lays it out: " +
                    "\"# Title\", \"## Section\", \"### Sub-section\", \"- bullet\", \"1. numbered\", \"| a | b |\" for a table " +
                    "(its first row is the header), a blank line between parts, and any other line is a paragraph. " +
                    "Write the whole document in content; call it again with the same name and overwrite=true to replace it.",
                schema(
                    required = listOf("format", "content"),
                    props = mapOf(
                        "format" to enumProp("Document format.", listOf("docx", "pdf", "txt", "md", "csv")),
                        "name" to prop("string", "File name with or without its extension, such as \"report\" or \"report.docx\"; without one it is made from the title."),
                        "title" to prop("string", "The document's title, drawn at the top (docx and pdf)."),
                        "content" to prop("string", "The whole document as Markdown-lite (see the tool description)."),
                        "overwrite" to prop("boolean", "True to replace a document with the same name (default false: a new name gets \" (2)\")."),
                    ),
                ),
            ),
            ToolSpec(
                "read_document",
                "Read a document's text: a .docx, .pdf, .txt, .md or .csv in the app's document folder, such as one this " +
                    "app made earlier. The text comes back as Markdown-lite (headings, lists and tables kept). A scanned " +
                    "PDF has no text and says so.",
                schema(required = listOf("path"), props = mapOf("path" to filePath)),
            ),
            ToolSpec(
                "list_documents",
                "List the documents in the app's document folder, newest first, with their size.",
                schema(),
            ),
        )
    }
}
