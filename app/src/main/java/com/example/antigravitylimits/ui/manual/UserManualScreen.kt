package com.example.antigravitylimits.ui.manual

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserManualScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val manualContent = remember {
        try {
            context.assets.open("USER_MANUAL.md").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            "# User Manual\n\nFailed to load manual from assets: ${e.message}"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "User & Operator Manual",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            RenderMarkdownDocument(content = manualContent)
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
fun RenderMarkdownDocument(content: String) {
    val rawLines = content.lines()
    val lines = mutableListOf<String>()

    // 1. Parse and strip YAML frontmatter
    var inFrontmatter = false
    var frontmatterParsed = false
    var manualVersion = "2.10.0"

    var idx = 0
    while (idx < rawLines.size) {
        val line = rawLines[idx]
        if (idx == 0 && line.trim() == "---") {
            inFrontmatter = true
            idx++
            continue
        }
        if (inFrontmatter) {
            if (line.trim() == "---") {
                inFrontmatter = false
                frontmatterParsed = true
            } else if (line.startsWith("version:")) {
                manualVersion = line.removePrefix("version:").trim().trim('"')
            }
            idx++
            continue
        }
        lines.add(line)
        idx++
    }

    if (frontmatterParsed) {
        // Document metadata header card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Canonical Manual",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "v$manualVersion",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onBackgroundColor = MaterialTheme.colorScheme.onBackground

    var inCodeBlock = false
    val currentCodeBlock = mutableListOf<String>()

    var i = 0
    while (i < lines.size) {
        val line = lines[i]

        // Code block toggle
        if (line.startsWith("```")) {
            if (inCodeBlock) {
                val codeText = currentCodeBlock.joinToString("\n")
                currentCodeBlock.clear()
                CodeSnippetCard(code = codeText)
                inCodeBlock = false
            } else {
                inCodeBlock = true
            }
            i++
            continue
        }

        if (inCodeBlock) {
            currentCodeBlock.add(line)
            i++
            continue
        }

        // Table block handling
        if (line.trim().startsWith("|") && line.trim().endsWith("|")) {
            val tableLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith("|") && lines[i].trim().endsWith("|")) {
                tableLines.add(lines[i].trim())
                i++
            }
            RenderMarkdownTable(tableLines, primaryColor, onSurfaceColor)
            continue
        }

        // Headers
        when {
            line.startsWith("# ") -> {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = parseMarkdownSpans(line.removePrefix("# ").trim(), primaryColor, onBackgroundColor),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Black,
                        color = primaryColor
                    )
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            line.startsWith("## ") -> {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = parseMarkdownSpans(line.removePrefix("## ").trim(), primaryColor, onBackgroundColor),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = onBackgroundColor
                    )
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            line.startsWith("### ") -> {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = parseMarkdownSpans(line.removePrefix("### ").trim(), primaryColor, onBackgroundColor),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            line.startsWith("#### ") -> {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = parseMarkdownSpans(line.removePrefix("#### ").trim(), primaryColor, onBackgroundColor),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = onSurfaceColor
                    )
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            line.startsWith("---") -> {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            line.startsWith("- ") || line.startsWith("* ") -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = primaryColor,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text(
                        text = parseMarkdownSpans(line.substring(2).trim(), primaryColor, onBackgroundColor),
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp)
                    )
                }
            }
            line.startsWith("> ") -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(10.dp)
                ) {
                    Text(
                        text = parseMarkdownSpans(line.removePrefix("> ").trim(), primaryColor, onSurfaceColor),
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    )
                }
            }
            line.isNotBlank() -> {
                Text(
                    text = parseMarkdownSpans(line, primaryColor, onBackgroundColor),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = onBackgroundColor.copy(alpha = 0.9f),
                        lineHeight = 20.sp
                    ),
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
            else -> {
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
        i++
    }

    if (inCodeBlock && currentCodeBlock.isNotEmpty()) {
        CodeSnippetCard(code = currentCodeBlock.joinToString("\n"))
    }
}

@Composable
fun RenderMarkdownTable(
    tableLines: List<String>,
    primaryColor: Color,
    onSurfaceColor: Color
) {
    if (tableLines.isEmpty()) return

    val parsedRows = tableLines.map { rawLine ->
        rawLine.trim().removeSurrounding("|", "|").split("|").map { it.trim() }
    }

    val headerRow = parsedRows.firstOrNull() ?: return
    val dataRows = parsedRows.drop(1).filterNot { row ->
        row.all { it.all { ch -> ch == '-' || ch == ':' } }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.4f)
        )
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                    .padding(8.dp)
            ) {
                headerRow.forEachIndexed { colIdx, colText ->
                    Text(
                        text = parseMarkdownSpans(colText, primaryColor, onSurfaceColor),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            color = primaryColor
                        ),
                        modifier = Modifier.weight(if (colIdx == 0) 1.2f else 2f)
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            )

            // Rows
            dataRows.forEachIndexed { rowIdx, rowCells ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    rowCells.forEachIndexed { colIdx, cellText ->
                        Text(
                            text = parseMarkdownSpans(cellText, primaryColor, onSurfaceColor),
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                            modifier = Modifier.weight(if (colIdx == 0) 1.2f else 2f)
                        )
                    }
                }
                if (rowIdx < dataRows.size - 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 2.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f)
                    )
                }
            }
        }
    }
}

fun parseMarkdownSpans(text: String, primaryColor: Color, onBackgroundColor: Color): AnnotatedString {
    return buildAnnotatedString {
        var cursor = 0
        val regex = Regex("""(\*\*([^*]+)\*\*)|(\*([^*]+)\*)|(`([^`]+)`)""")
        val matches = regex.findAll(text)
        for (match in matches) {
            if (match.range.first > cursor) {
                append(text.substring(cursor, match.range.first))
            }
            when {
                match.value.startsWith("**") && match.value.endsWith("**") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = primaryColor)) {
                        append(match.groupValues[2])
                    }
                }
                match.value.startsWith("*") && match.value.endsWith("*") -> {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(match.groupValues[4])
                    }
                }
                match.value.startsWith("`") && match.value.endsWith("`") -> {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor
                        )
                    ) {
                        append(match.groupValues[6])
                    }
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
}

@Composable
fun CodeSnippetCard(code: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
        )
    ) {
        Text(
            text = code,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.padding(12.dp)
        )
    }
}
