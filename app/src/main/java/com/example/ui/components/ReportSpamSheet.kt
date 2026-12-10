package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.CallerCategory
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReportPrefill(
    val number: String = "",
    val callerName: String = "",
    val source: String = "manual",
)

private val quickSpamReasons = listOf(
    "Asked for OTP / bank PIN",
    "Impersonated government / IRS",
    "Automated warranty robocall",
    "Fake delivery / unpaid toll link",
    "Aggressive telemarketing",
    "Silent / hang-up call",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReportSpamSheet(
    prefill: ReportPrefill,
    onDismiss: () -> Unit,
    onSubmit: (
        number: String,
        callerName: String,
        category: String,
        reason: String,
        alsoBlock: Boolean,
    ) -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var number by remember(prefill.number) { mutableStateOf(prefill.number) }
    var callerName by remember(prefill.callerName) { mutableStateOf(prefill.callerName) }
    var selectedCategory by remember { mutableStateOf(CallerCategory.SCAM) }
    var reason by remember { mutableStateOf("") }
    var alsoBlock by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val spamCategories = listOf(
        CallerCategory.SCAM,
        CallerCategory.ROBOCALL,
        CallerCategory.TELEMARKETER,
        CallerCategory.FINANCE,
        CallerCategory.OTHER,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Flag,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Column {
                    Text(
                        text = "Report Spam Number",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Helps protect all CallShield users in real time",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = number,
                onValueChange = {
                    number = it
                    errorMsg = null
                },
                label = { Text("Phone number or sender ID") },
                placeholder = { Text("+1 800-555-0199") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("report_number_input"),
            )

            OutlinedTextField(
                value = callerName,
                onValueChange = { callerName = it },
                label = { Text("Suspected caller name (optional)") },
                placeholder = { Text("e.g. Fake Bank Security") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("report_caller_name_input"),
            )

            Text(
                text = "Spam Category",
                style = MaterialTheme.typography.titleSmall,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                spamCategories.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) },
                    )
                }
            }

            Text(
                text = "Reason (optional quick tags or details)",
                style = MaterialTheme.typography.titleSmall,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                quickSpamReasons.forEach { suggestion ->
                    FilterChip(
                        selected = reason == suggestion,
                        onClick = {
                            reason = if (reason == suggestion) "" else suggestion
                        },
                        label = { Text(suggestion, style = MaterialTheme.typography.bodySmall) },
                    )
                }
            }

            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.take(300) },
                label = { Text("Describe what happened (optional)") },
                placeholder = { Text("e.g. Claimed my account was locked and sent a phishing link") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("report_reason_input"),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Checkbox(
                    checked = alsoBlock,
                    onCheckedChange = { alsoBlock = it },
                    modifier = Modifier.testTag("report_also_block_checkbox"),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Also add to my personal blocklist",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (errorMsg != null) {
                Text(
                    text = errorMsg ?: "",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (number.trim().length < 3) {
                            errorMsg = "Enter a valid phone number or sender ID."
                        } else {
                            onSubmit(
                                number.trim(),
                                callerName.trim().ifBlank { selectedCategory.label },
                                selectedCategory.wireValue,
                                reason.trim(),
                                alsoBlock,
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("submit_spam_report_button"),
                ) {
                    Text("Submit Spam Report", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun CallStatusPill(
    eventType: String,
    riskScore: Int,
) {
    val (label, containerColor, contentColor, icon) = when {
        eventType == "blocked_call" || eventType == "blocked_sms" || eventType == "outgoing_spam" || riskScore >= 70 -> Quad(
            "SPAM",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.error,
            Icons.Filled.GppBad,
        )
        eventType == "identified_call" || eventType == "outgoing_identified" || eventType == "safe_sms" -> Quad(
            "IDENTIFIED",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.secondary,
            Icons.Filled.Verified,
        )
        else -> Quad(
            "UNKNOWN",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.tertiary,
            Icons.AutoMirrored.Filled.HelpOutline,
        )
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun StirStatusBadge(stirVerification: String) {
    val (text, tint, containerColor) = when (stirVerification) {
        "verified" -> Triple(
            "STIR Verified",
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
        )
        "failed" -> Triple(
            "Spoof Risk",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
        )
        else -> Triple(
            "Unverified",
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        )
    }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (stirVerification == "failed") {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = "Carrier spoof risk",
                    tint = tint,
                    modifier = Modifier.size(12.dp),
                )
            } else if (stirVerification == "verified") {
                Icon(
                    imageVector = Icons.Filled.Verified,
                    contentDescription = "Carrier verified",
                    tint = tint,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

fun formatTimestamp(timestamp: Timestamp?): String {
    val date: Date = timestamp?.toDate() ?: return "Just now"
    val now = System.currentTimeMillis()
    val diffMinutes = ((now - date.time) / 60_000L).coerceAtLeast(0L)
    val relative = when {
        diffMinutes < 1 -> "Just now"
        diffMinutes < 60 -> "${diffMinutes}m ago"
        diffMinutes < 1440 -> "${diffMinutes / 60}h ago"
        else -> "${diffMinutes / 1440}d ago"
    }
    val exact = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(date)
    return "$relative • $exact"
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
