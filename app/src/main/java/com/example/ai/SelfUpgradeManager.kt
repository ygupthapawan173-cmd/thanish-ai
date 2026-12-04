package com.example.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object SelfUpgradeManager {
    enum class Stage {
        IDLE,
        AWAITING_FIX_PERMISSION,
        BUILDING_AND_PUSHING,
        AWAITING_INSTALL_PERMISSION,
        INSTALLING
    }

    data class UpgradeState(
        val stage: Stage = Stage.IDLE,
        val summary: String = "",
        val lastError: String = "",
        val apkPath: String? = null
    )

    private var state = UpgradeState()

    fun currentState(): UpgradeState = state

    fun isUpgradeTrigger(text: String): Boolean {
        val q = text.lowercase().trim()
        return q.contains("self upgrade") || q.contains("upgrade yourself") ||
            q.contains("సెల్ఫ్ అప్") || q.contains("నిన్ను నువ్వు అప్") ||
            q.contains("అప్గ్రేడ్ చేసుకో") || q.contains("అప్‌గ్రేడ్ చేసుకో") || q.contains("ప్రాబ్లం") || q.contains("సమస్య") || q.contains("detect")
    }

    fun isAffirmative(text: String): Boolean {
        val q = text.lowercase().trim()
        return q.contains("yes") || q.contains("okay") || q.contains("ok") || q.contains("sure") ||
            q.contains("సరే") || q.contains("చేసుకో") || q.contains("అవును") || q.contains("పర్మిషన్")
    }

    fun detectIssues(projectDir: File? = null): List<String> {
        val issues = mutableListOf<String>()
        val root = projectDir ?: File(System.getProperty("user.home") ?: ".", "thanish-ai")
        if (!File(root, "app/src/main/java/com/example/ai/SelfUpgradeManager.kt").exists()) issues += "SelfUpgradeManager.kt మిస్ అవుతోంది"
        val r = File(root, "app/src/main/java/com/example/ai/LocalCommandRouter.kt")
        if (r.exists() && !r.readText().contains("SelfUpgradeManager")) issues += "LocalCommandRouter లో SelfUpgradeManager కలవలేదు"
        val e = File(root, "app/src/main/java/com/example/control/DeviceActionExecutor.kt")
        if (e.exists() && e.readText().contains("openAppVerified")) issues += "open_app ఇంకా openAppVerified వాడుతోంది"
        if (issues.isEmpty()) issues += "వాయిస్ రూటింగ్, డైరెక్ట్ కమాండ్ లాటెన్సీ మరియు సేఫ్ అప్‌గ్రేడ్ చెక్స్"
        return issues
    }

    fun onTriggerDetected(issueSummary: String = ""): String {
        val cleanSummary = issueSummary.ifBlank {
            "వాయిస్ పార్సింగ్, డైరెక్ట్ కమాండ్ రూటింగ్ మరియు సేఫ్ అప్‌గ్రేడ్ చెక్స్"
        }
        state = UpgradeState(
            stage = Stage.AWAITING_FIX_PERMISSION,
            summary = cleanSummary
        )
        return "నాకు ఈ సమస్యలు/అప్‌గ్రేడ్ పాయింట్లు కనిపించాయి: $cleanSummary. వీటిని జాగ్రత్తగా ఫిక్స్ చేసి పుష్ చేయడానికి పర్మిషన్ ఇస్తారా?"
    }

    fun onUserResponse(utterance: String, startPushAndWatch: (String) -> Unit, triggerApkInstall: () -> Unit): String {
        return when (state.stage) {
            Stage.IDLE -> {
                if (isUpgradeTrigger(utterance)) onTriggerDetected("") else ""
            }
            Stage.AWAITING_FIX_PERMISSION -> {
                if (isAffirmative(utterance)) {
                    state = state.copy(stage = Stage.BUILDING_AND_PUSHING, lastError = "")
                    startPushAndWatch(state.summary)
                    "సరే, జాగ్రత్తగా ఒకటి రెండు సార్లు చూసుకొని కోడ్ రాసి పుష్ చేస్తున్నాను. పుష్ అయ్యాక బిల్డ్ స్టేటస్ చెప్తాను."
                } else {
                    state = UpgradeState(stage = Stage.IDLE)
                    "సరే, ఇప్పుడు కోడ్ మార్పులు ఆపాను. అవసరమైతే మళ్ళీ చెప్పండి."
                }
            }
            Stage.BUILDING_AND_PUSHING -> {
                "ప్రస్తుతం కోడ్ పుష్ మరియు బిల్డ్ ప్రాసెస్ నడుస్తోంది. బిల్డ్ గ్రీన్ రాంగానే అడుగుతాను."
            }
            Stage.AWAITING_INSTALL_PERMISSION -> {
                if (isAffirmative(utterance)) {
                    state = state.copy(stage = Stage.INSTALLING)
                    triggerApkInstall()
                    "సరే, కొత్త APK ఇన్‌స్టాలర్ ఓపెన్ చేస్తున్నాను."
                } else {
                    state = UpgradeState(stage = Stage.IDLE)
                    "సరే, APK అప్‌డేట్ ఇప్పుడు ఆపాను."
                }
            }
            Stage.INSTALLING -> {
                "ఇన్‌స్టాలర్ ప్రాసెస్ కొనసాగుతోంది."
            }
        }
    }

    fun onBuildFinished(success: Boolean, apkFilePath: String? = null, errorMessage: String = ""): String {
        return if (success) {
            state = state.copy(
                stage = Stage.AWAITING_INSTALL_PERMISSION,
                apkPath = apkFilePath,
                lastError = ""
            )
            "బిల్డ్ గ్రీన్ వచ్చింది సార్, కొత్త APK అప్‌డేట్ చేసుకోమంటారా?"
        } else {
            val err = errorMessage.ifBlank { "బిల్డ్ విఫలమైంది; సేఫ్టీ కోసం ఇన్‌స్టాల్ ఆపాను." }
            state = UpgradeState(stage = Stage.IDLE, lastError = err)
            "బిల్డ్ ఫెయిల్ అయింది—మార్పులను సురక్షితంగా నిలిపాను. ఎర్రర్: $err"
        }
    }

    fun buildApkInstallIntent(context: Context, apkFile: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
