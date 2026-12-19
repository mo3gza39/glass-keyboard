// Builds the keyboard's word lists (lex_<lang>.bin) from the text sources in tools/lexicon/data. It compiles the very
// same reader/writer code the app ships (app/src/main/java/com/glass/keyboard/lex), so the file always matches the app.
plugins { id("org.jetbrains.kotlin.jvm") }

sourceSets["main"].kotlin.srcDir("../app/src/main/java/com/glass/keyboard/lex")
