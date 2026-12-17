package app.template.patches.bitchord

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val BRIDGE = "Lapp/template/extension/NativeStoryBridge;"
private const val PLAYER = "Lcom/music/bitchord/ui/player/"
private const val REQUEST = PLAYER + "LyricsShareRequest;"
private const val BACKGROUND = PLAYER + "ShareBackground;"

private val songShareFingerprint = Fingerprint(
    definingClass = "Lcom/music/bitchord/MainActivityKt\$\$ExternalSyntheticLambda36;",
    filters = listOf(
        string("https://music.youtube.com/watch?v="),
        methodCall(name = "createChooser"),
        methodCall(name = "startActivity")
    ),
    custom = { method, _ -> method.name == "invoke" }
)
private val playerFingerprint = Fingerprint(
    definingClass = PLAYER + "NowPlayingScreenKt;",
    filters = listOf(methodCall(name = "rememberLyricsPicker")),
    custom = { method, _ -> method.name == "NowPlayingScreen-iAs8XrQ" }
)
private val sheetFingerprint = Fingerprint(
    definingClass = PLAYER + "AndroidLyricsShareSheetKt;",
    filters = listOf(methodCall(name = "cached")),
    custom = { method, _ -> method.name == "AndroidLyricsShareSheet" }
)
private val videoFingerprint = Fingerprint(
    definingClass = PLAYER + "LyricsShareVideoKt;",
    filters = listOf(methodCall(name = "shareTimeline")),
    custom = { method, _ -> method.name == "exportLyricsVideo" }
)
private val attemptFingerprint = Fingerprint(
    definingClass = PLAYER + "LyricsShareVideoKt;",
    filters = listOf(methodCall(name = "createForWidthAndHeight")),
    custom = { method, _ -> method.name == "exportLyricsVideo\$attempt" }
)

@Suppress("unused")
val canvasStorySharePatch = patch(
    name = "BitChord Canvas Share (experimental)",
    description = "Open the native Spotify Canvas Story sharing sheet with a timed audio excerpt. Retains the original song link. Exact BitChord 1.10.1 only.",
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
        // Match the actual release DEX, not unoptimized source descriptors.
        val player = playerFingerprint.method
        val playerCode = player.implementation!!
        val playerInsns = playerCode.instructions.toList()
        require(playerCode.registerCount == 275 &&
            player.parameterTypes[0].toString() == "Lcom/music/bitchord/data/model/Song;" &&
            player.parameterTypes[4].toString() == "Lcom/music/bitchord/playback/PlaybackPosition;") {
            "Unexpected player register layout; refusing incompatible patch"
        }
        val stateRead = playerInsns.indices.single { i ->
            val ins = playerInsns[i]
            ins.opcode == Opcode.CHECK_CAST &&
                ((ins as? ReferenceInstruction)?.reference as? TypeReference)?.type == REQUEST &&
                i >= 2 &&
                playerInsns[i - 1].opcode == Opcode.MOVE_RESULT_OBJECT &&
                ((playerInsns[i - 2] as? ReferenceInstruction)?.reference as? MethodReference)?.name == "getValue" &&
                (playerInsns[i - 2] as? RegisterRangeInstruction)?.startRegister == 122
        } - 2
        player.addInstructions(stateRead,
            "invoke-static/range {v122 .. v122}, $BRIDGE->bindShareState(Ljava/lang/Object;)V")
        player.addInstructions(0, """
            invoke-static/range {p0 .. p0}, $BRIDGE->rememberSong(Ljava/lang/Object;)V
            invoke-static/range {p4 .. p4}, $BRIDGE->rememberPosition(Ljava/lang/Object;)V
        """.trimIndent())

        val matchedCall = songShareFingerprint.instructionMatches[2]
        val call = matchedCall.getInstruction<FiveRegisterInstruction>()
        require(call.registerCount == 2 && call.registerC == 0 && call.registerD == 1 &&
            songShareFingerprint.method.implementation!!.registerCount == 16) {
            "Unexpected song share callback register layout"
        }
        songShareFingerprint.method.replaceInstruction(
            matchedCall.index,
            "invoke-static {v0, v1, p0}, $BRIDGE->share(Landroid/content/Context;Landroid/content/Intent;Ljava/lang/Object;)V"
        )

        // Select the Spotify background only when our bridge opened the sheet.
        val sheet = sheetFingerprint.method
        val sheetCode = sheet.implementation!!
        require(sheetCode.registerCount == 36)
        val sheetInsns = sheetCode.instructions.toList()
        val gradient = sheetInsns.indices.single { i ->
            val ins = sheetInsns[i]
            val ref = (ins as? ReferenceInstruction)?.reference as? FieldReference
            ins.opcode == Opcode.SGET_OBJECT && ref?.definingClass == BACKGROUND && ref.name == "GRADIENT"
        }
        require((sheetInsns[gradient] as OneRegisterInstruction).registerA == 6)
        sheet.addInstructions(gradient + 1, """
            invoke-static {v2, v6}, $BRIDGE->preferredBackground(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v6
            check-cast v6, $BACKGROUND
        """.trimIndent())

        // Do not silently export a gradient or non-Spotify video for a Canvas request.
        // The original coroutine re-entry passes a null request, which the guard allows.
        val video = videoFingerprint.method
        require(video.implementation!!.registerCount == 26 &&
            video.parameterTypes[1].toString() == REQUEST &&
            video.parameterTypes[2].toString() == "Lcom/music/bitchord/data/canvas/CanvasArtwork;")
        video.addInstructions(0, """
            invoke-static/range {p1 .. p2}, $BRIDGE->canExport(Ljava/lang/Object;Ljava/lang/Object;)Z
            move-result v0
            if-nez v0, :continue_export
            const/4 v0, 0x0
            return-object v0
            :continue_export
            nop
        """.trimIndent())

        // The release optimizer inlined clipEffects. Filter its exact effect list
        // for our request only; all normal lyrics shares remain unchanged.
        val attempt = attemptFingerprint.method
        val attemptCode = attempt.implementation!!
        require(attemptCode.registerCount == 44)
        val attemptInsns = attemptCode.instructions.toList()
        val effects = attemptInsns.indices.single { i ->
            val ref = (attemptInsns[i] as? ReferenceInstruction)?.reference as? MethodReference
            val reg = attemptInsns[i] as? FiveRegisterInstruction
            ref?.definingClass == "Landroidx/media3/transformer/Effects;" &&
                ref.name == "<init>" && reg?.registerC == 2 && reg.registerD == 4 && reg.registerE == 1 &&
                i >= 2 &&
                ((attemptInsns[i - 2] as? ReferenceInstruction)?.reference as? MethodReference)?.name == "asList"
        }
        require(attemptInsns[effects - 1].opcode == Opcode.MOVE_RESULT_OBJECT &&
            (attemptInsns[effects - 1] as OneRegisterInstruction).registerA == 1)
        attempt.addInstructions(effects, """
            invoke-static {v1, v5}, $BRIDGE->storyEffects(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
            move-result-object v1
        """.trimIndent())
    }
}
