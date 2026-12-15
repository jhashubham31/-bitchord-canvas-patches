package app.template.patches.bitchord

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

/**
 * Experimental hook for the song-specific share callback in BitChord v1.10.1.
 *
 * The original chooser Intent is passed to the extension. It still contains the
 * song link and title; the extension offers PNG, MP4 and the original link.
 *
 * Intentionally fails to patch if the expected bytecode does not match.
 */
private val songShareFingerprint = Fingerprint(
    filters = listOf(
        string("https://music.youtube.com/watch?v="),
        methodCall(name = "createChooser"),
        methodCall(name = "startActivity")
    )
)

@Suppress("unused")
val canvasStorySharePatch = patch(
    name = "BitChord Canvas Share (experimental)",
    description = "Adds an image story, animated video story and original link choice to the song share menu. Supports BitChord 1.10.1 only.",
    default = false,
) {
    compatibleWith(
        Compatibility(
            name = "BitChord",
            packageName = "com.music.bitchord",
            apkFileType = ApkFileType.APK,
            targets = listOf(AppTarget(version = "1.10.1"))
        )
    )
    extendWith("extensions/extension.mpe")
    execute {
        val matchedCall = songShareFingerprint.instructionMatches[2]
        val call = matchedCall.getInstruction<FiveRegisterInstruction>()
        require(call.registerCount == 2) {
            "Unexpected BitChord share call: expected context + intent"
        }
        songShareFingerprint.method.replaceInstruction(
            matchedCall.index,
            "invoke-static {v${call.registerC}, v${call.registerD}}, " +
                "Lapp/template/extension/ShareInterceptor;->share(Landroid/content/Context;Landroid/content/Intent;)V"
        )
    }
}
