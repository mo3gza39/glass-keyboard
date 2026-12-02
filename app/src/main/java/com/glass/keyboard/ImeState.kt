package com.glass.keyboard

/** What fills the area under the toolbar: the letters, or one of the panels. */
internal enum class Mode(
    /** The toolbar button that opens it (it shows as active while the panel is open); null for the letters. */
    val tool: String?
) {
    KEYS(null), EMOJI("emoji"), CLIP("clip"), QUICK_SETTINGS("settings"), GIF("gif"), SIZE("size"), MORE("more");

    companion object {
        /** The panel a toolbar button opens, or null when the button does something else. */
        fun forTool(id: String) = entries.firstOrNull { it.tool == id }
    }
}

/** The kind of field being typed in. Email and web-address fields get the Latin letters, no auto-correct and no shortcuts. */
internal enum class FieldKind { TEXT, EMAIL, URL }
