package com.superglobalpeq.app.dsp

import com.superglobalpeq.app.model.EqPreset
import com.superglobalpeq.app.model.FilterType
import com.superglobalpeq.app.model.PeqBand
import com.superglobalpeq.app.model.PeqChannelTarget
import com.superglobalpeq.app.model.PresetGain
import com.superglobalpeq.app.model.SwapPosition
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.pow

object EqualizerApoParser {
    data class ParseResult(
        val preset: EqPreset,
        val warnings: List<String>
    )

    private val quveSwapRegex = Regex(
        """^\s*#\s*Quve-ChannelSwap\s*:\s*(true|false|on|off|1|0)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val quveSwapPosRegex = Regex(
        """^\s*#\s*Quve-SwapPosition\s*:\s*([A-Za-z_]+)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val outputGainRegex = Regex(
        """^#\s*YinYang-Output-Gain\s*:\s*([+-]?\d+(?:\.\d+)?)\s+(main|match)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val sectionGainsRegex = Regex(
        """^#\s*YinYang-Section-Gains\s*:\s*([+-]?[0-9.]+)\s+([+-]?[0-9.]+)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val preampRegex = Regex(
        """^\s*Preamp\s*:\s*([+-]?\d+(?:[.,]\d+)?)\s*(?:dB)?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val channelRegex = Regex("""^\s*Channel\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val filterHeaderRegex = Regex(
        """^\s*Filter(?:\s+\d+)?\s*:\s*(ON|OFF)\s+([A-Za-z]+)\s+Fc\s+(\d+(?:[.,]\d+)?)\s*(?:Hz)?(.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val gainRegex = Regex("""\bGain\s+([+-]?\d+(?:[.,]\d+)?)\s*(?:dB)?""", RegexOption.IGNORE_CASE)
    private val qRegex = Regex("""\bQ\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val bwOctRegex = Regex("""\bBW\s+Oct\s+(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)

    // REW writes its unused filter slots this way.
    private val emptyFilterRegex = Regex("""^Filter(?:\s+\d+)?\s*:\s*(ON|OFF)\s+None\b.*$""", RegexOption.IGNORE_CASE)
    private val thousandsRegex = Regex("""\d{1,2},\d{3}""")
    private val commaDecimalRegex = Regex("""\d,\d""")

    /** "Fc 10,000 Hz" is ten kilohertz, unless the rest of the line also writes its decimals with a comma. */
    private fun frequency(value: String, rest: String): Double? =
        if (thousandsRegex.matches(value) && !commaDecimalRegex.containsMatchIn(rest)) value.replace(",", "").toDoubleOrNull()
        else value.replace(',', '.').toDoubleOrNull()

    /** Equalizer APO's own values for a filter written without Q. */
    private fun defaultQ(type: FilterType) = if (type == FilterType.NO) 30.0 else 0.7071

    fun parse(
        text: String,
        presetName: String,
        existingId: String? = null
    ): ParseResult {
        // Null while the file sets a channel this phone does not play, such as a center speaker.
        var currentTarget: PeqChannelTarget? = PeqChannelTarget.COMMON
        var commonPreamp = 0.0
        var leftPreamp = 0.0
        var rightPreamp = 0.0
        var gain = PresetGain()
        var outputInMatch = false
        val commonBands = mutableListOf<PeqBand>()
        val leftBands = mutableListOf<PeqBand>()
        val rightBands = mutableListOf<PeqBand>()
        var channelSwap = false
        var swapPosition = SwapPosition.BEFORE_INDEPENDENT_EQ
        val warnings = mutableListOf<String>()

        text.lineSequence().forEachIndexed { idx, rawLine ->
            val lineNo = idx + 1
            val trimmedRaw = rawLine.trim()
            quveSwapRegex.matchEntire(trimmedRaw)?.let { m ->
                val v = m.groupValues[1].lowercase(Locale.US)
                channelSwap = v == "true" || v == "on" || v == "1"
                return@forEachIndexed
            }
            quveSwapPosRegex.matchEntire(trimmedRaw)?.let { m ->
                val name = m.groupValues[1].uppercase(Locale.US)
                SwapPosition.entries.firstOrNull { it.name == name }?.let { swapPosition = it }
                return@forEachIndexed
            }
            outputGainRegex.matchEntire(trimmedRaw)?.let { match ->
                gain = gain.copy(outputDb = match.groupValues[1].toDouble())
                outputInMatch = match.groupValues[2].equals("match", ignoreCase = true)
                return@forEachIndexed
            }
            sectionGainsRegex.matchEntire(trimmedRaw)?.let { match ->
                gain = gain.copy(mainOnlyDb = match.groupValues[1].toDoubleOrNull(),
                    matchOnlyDb = match.groupValues[2].toDoubleOrNull())
                return@forEachIndexed
            }
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed

            channelRegex.matchEntire(line)?.let { m ->
                val chSpec = m.groupValues[1].trim().uppercase(Locale.US)
                val tokens = chSpec.split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }
                val left = tokens.any { it == "L" || it == "1" || it == "LEFT" }
                val right = tokens.any { it == "R" || it == "2" || it == "RIGHT" }
                currentTarget = when {
                    "ALL" in tokens || left && right -> PeqChannelTarget.COMMON
                    left -> PeqChannelTarget.LEFT
                    right -> PeqChannelTarget.RIGHT
                    else -> null
                }
                if (currentTarget == null) warnings.add("L$lineNo: Skipped channel $chSpec")
                return@forEachIndexed
            }

            preampRegex.matchEntire(line)?.let { m ->
                val db = m.groupValues[1].replace(',', '.').toDoubleOrNull()
                if (db == null) {
                    warnings.add("L$lineNo: Failed to parse Preamp value")
                } else {
                    when (currentTarget) {
                        PeqChannelTarget.COMMON -> commonPreamp += db
                        PeqChannelTarget.LEFT -> leftPreamp += db
                        PeqChannelTarget.RIGHT -> rightPreamp += db
                        null -> warnings.add("L$lineNo: Skipped a preamp for another channel")
                    }
                }
                return@forEachIndexed
            }

            if (emptyFilterRegex.matches(line)) return@forEachIndexed

            filterHeaderRegex.matchEntire(line)?.let { m ->
                val enabled = m.groupValues[1].equals("ON", ignoreCase = true)
                val typeToken = m.groupValues[2]
                val type = FilterType.fromApoToken(typeToken)
                val tail = m.groupValues[4]
                val freq = frequency(m.groupValues[3], tail)

                if (type == null || freq == null) {
                    warnings.add("L$lineNo: Unsupported filter format ($line)")
                    return@forEachIndexed
                }

                val gain = gainRegex.find(tail)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val explicitQ = qRegex.find(tail)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                val bwOct = bwOctRegex.find(tail)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                val resolvedQ = when {
                    explicitQ != null -> explicitQ
                    bwOct != null && bwOct > 0.0 -> {
                        val twoPowBw = 2.0.pow(bwOct)
                        kotlin.math.sqrt(twoPowBw) / (twoPowBw - 1.0)
                    }
                    else -> defaultQ(type)
                }

                val band = PeqBand(
                    enabled = enabled,
                    type = type,
                    frequencyHz = freq,
                    gainDb = gain,
                    q = resolvedQ
                )
                when (currentTarget) {
                    PeqChannelTarget.COMMON -> commonBands.add(band)
                    PeqChannelTarget.LEFT -> leftBands.add(band)
                    PeqChannelTarget.RIGHT -> rightBands.add(band)
                    null -> warnings.add("L$lineNo: Skipped a filter for another channel")
                }
                return@forEachIndexed
            }

            if (!line.startsWith("GraphicEQ", ignoreCase = true) &&
                !line.startsWith("Stage", ignoreCase = true) &&
                !line.startsWith("Include", ignoreCase = true)
            ) {
                warnings.add("L$lineNo: Skipped unrecognized line ($line)")
            } else {
                warnings.add("L$lineNo: Skipped non-PEQ command ($line)")
            }
        }

        // The TXT's ordinary preamps carry the intended gain for APO and older Phone EQ imports.
        if (outputInMatch) {
            leftPreamp -= gain.outputDb
            rightPreamp -= gain.outputDb
        } else {
            commonPreamp -= gain.outputDb
        }

        val preset = if (existingId != null) {
            EqPreset(
                id = existingId,
                name = presetName,
                commonPreampDb = commonPreamp,
                commonBands = commonBands,
                leftPreampDb = leftPreamp,
                leftBands = leftBands,
                rightPreampDb = rightPreamp,
                rightBands = rightBands,
                channelSwap = channelSwap,
                swapPosition = swapPosition,
                gain = gain
            )
        } else {
            EqPreset(
                name = presetName,
                commonPreampDb = commonPreamp,
                commonBands = commonBands,
                leftPreampDb = leftPreamp,
                leftBands = leftBands,
                rightPreampDb = rightPreamp,
                rightBands = rightBands,
                channelSwap = channelSwap,
                swapPosition = swapPosition,
                gain = gain
            )
        }
        return ParseResult(preset, warnings)
    }

    fun parseSingleSection(text: String): Pair<Double?, List<PeqBand>> {
        var preamp: Double? = null
        val bands = mutableListOf<PeqBand>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            preampRegex.matchEntire(line)?.let { m ->
                preamp = m.groupValues[1].replace(',', '.').toDoubleOrNull()
                return@forEach
            }
            filterHeaderRegex.matchEntire(line)?.let { m ->
                val enabled = m.groupValues[1].equals("ON", ignoreCase = true)
                val type = FilterType.fromApoToken(m.groupValues[2]) ?: return@forEach
                val tail = m.groupValues[4]
                val freq = frequency(m.groupValues[3], tail) ?: return@forEach
                val gain = gainRegex.find(tail)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val q = qRegex.find(tail)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: defaultQ(type)
                bands.add(
                    PeqBand(
                        enabled = enabled,
                        type = type,
                        frequencyHz = freq.coerceIn(PeqBand.frequencyRange),
                        gainDb = gain.coerceIn(PeqBand.gainRange),
                        q = q.coerceIn(PeqBand.qRange)
                    )
                )
            }
        }
        return preamp to bands
    }

    fun export(preset: EqPreset): String {
        fun number(value: Double) = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
        return buildString {
            if (preset.channelSwap || preset.swapPosition != SwapPosition.BEFORE_INDEPENDENT_EQ) {
                appendLine("# Quve-ChannelSwap: ${preset.channelSwap}")
                appendLine("# Quve-SwapPosition: ${preset.swapPosition.name}")
            }
            val output = preset.gain.outputDb
            val hasMain = preset.commonBands.isNotEmpty() || preset.commonPreampDb != 0.0
            val hasMatch = preset.leftBands.isNotEmpty() || preset.rightBands.isNotEmpty() ||
                preset.leftPreampDb != 0.0 || preset.rightPreampDb != 0.0
            val outputInMatch = !hasMain && hasMatch
            if (output != 0.0) {
                val scope = if (outputInMatch) "match" else "main"
                appendLine("# YinYang-Output-Gain: ${number(output)} $scope")
            }
            val mainOnly = preset.gain.mainOnlyDb
            val matchOnly = preset.gain.matchOnlyDb
            if (mainOnly != null && matchOnly != null) {
                appendLine("# YinYang-Section-Gains: ${number(mainOnly)} ${number(matchOnly)}")
            }
            fun appendSection(preamp: Double, bands: List<PeqBand>) {
                appendLine("Preamp: ${number(preamp)} dB")
                bands.forEachIndexed { index, band ->
                    val state = if (band.enabled) "ON" else "OFF"
                    append("Filter ${index + 1}: $state ${band.type.apoCode} Fc ${number(band.frequencyHz)} Hz")
                    if (band.type.supportsGain) append(" Gain ${number(band.gainDb)} dB")
                    appendLine(" Q ${number(band.q)}")
                }
            }
            val earMakeup = if (outputInMatch) output else 0.0
            appendSection(preset.commonPreampDb + (output - earMakeup), preset.commonBands)
            if (preset.leftBands.isNotEmpty() || preset.leftPreampDb != 0.0 || earMakeup != 0.0) {
                appendLine("Channel: L")
                appendSection(preset.leftPreampDb + earMakeup, preset.leftBands)
            }
            if (preset.rightBands.isNotEmpty() || preset.rightPreampDb != 0.0 || earMakeup != 0.0) {
                appendLine("Channel: R")
                appendSection(preset.rightPreampDb + earMakeup, preset.rightBands)
            }
        }
    }
}

object DefaultPresets {
    const val FLAT_PRESET_ID = "preset_flat"

    val FLAT_DEFAULT_NAMES = setOf("フラット (0 dB)", "Flat (0 dB)")

    fun createFlatPreset(name: String = "Flat (0 dB)"): EqPreset = EqPreset(
        id = FLAT_PRESET_ID,
        name = name,
        commonPreampDb = 0.0,
        commonBands = emptyList(),
        leftPreampDb = 0.0,
        leftBands = emptyList(),
        rightPreampDb = 0.0,
        rightBands = emptyList()
    ).withCapturedBaseline()
}
