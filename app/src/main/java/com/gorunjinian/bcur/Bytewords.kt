// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e, MIT License; see NOTICE).
// Changed for Permafrost in 2026: trimmed to what Permafrost reaches; its exceptions are
// IllegalArgumentExceptions, as all malformed input is.

package com.gorunjinian.bcur

/**
 * Bytewords encoding for Uniform Resources (UR).
 *
 * Based on BCR-2020-012 specification:
 * - 256 unique 4-letter English words (one per byte value)
 * - First and last letters uniquely identify each word: the minimal encoding, the one UR uses
 * - CRC32 checksum appended as 4 Bytewords
 *
 * Ported from https://github.com/sparrowwallet/hummingbird
 */
object Bytewords {

    private const val BYTEWORDS = "ableacidalsoapexaquaarchatomauntawayaxisbackbaldbarnbeltbetabiasbluebodybragbrewbulbbuzzcalmcashcatschefcityclawcodecolacookcostcruxcurlcuspcyandarkdatadaysdelidicedietdoordowndrawdropdrumdulldutyeacheasyechoedgeepicevenexamexiteyesfactfairfernfigsfilmfishfizzflapflewfluxfoxyfreefrogfuelfundgalagamegeargemsgiftgirlglowgoodgraygrimgurugushgyrohalfhanghardhawkheathelphighhillholyhopehornhutsicedideaidleinchinkyintoirisironitemjadejazzjoinjoltjowljudojugsjumpjunkjurykeepkenokeptkeyskickkilnkingkitekiwiknoblamblavalazyleaflegsliarlimplionlistlogoloudloveluaulucklungmainmanymathmazememomenumeowmildmintmissmonknailnavyneednewsnextnoonnotenumbobeyoboeomitonyxopenovalowlspaidpartpeckplaypluspoempoolposepuffpumapurrquadquizraceramprealredorichroadrockroofrubyruinrunsrustsafesagascarsetssilkskewslotsoapsolosongstubsurfswantacotasktaxitenttiedtimetinytoiltombtoystriptunatwinuglyundouniturgeuservastveryvetovialvibeviewvisavoidvowswallwandwarmwaspwavewaxywebswhatwhenwhizwolfworkyankyawnyellyogayurtzapszerozestzinczonezoom"

    private val minimalBytewordsList: List<String> by lazy {
        (0 until 256).map { i ->
            "${BYTEWORDS[i * 4]}${BYTEWORDS[(i * 4) + 3]}"
        }
    }

    fun encode(data: ByteArray): String {
        val dataWithChecksum = appendChecksum(data)

        return buildString {
            for (byte in dataWithChecksum) {
                append(minimalBytewordsList[byte.toInt() and 0xFF])
            }
        }
    }

    fun decode(encoded: String): ByteArray {
        val words = mutableListOf<String>()
        var i = 0
        while (i < encoded.length) {
            words.add(encoded.substring(i, minOf(i + 2, encoded.length)))
            i += 2
        }

        val bytes = ByteArray(words.size)

        for ((index, word) in words.withIndex()) {
            val byteValue = minimalBytewordsList.indexOf(word.lowercase())
            if (byteValue == -1) {
                throw InvalidBytewordsException("Unknown byteword: $word")
            }
            bytes[index] = byteValue.toByte()
        }

        return stripChecksum(bytes)
    }

    private fun appendChecksum(data: ByteArray): ByteArray {
        val crc = CRC32.compute(data)
        val checksum = CRC32.toBytes(crc)
        return data + checksum
    }

    private fun stripChecksum(dataWithChecksum: ByteArray): ByteArray {
        if (dataWithChecksum.size < 4) {
            throw InvalidChecksumException("Data too short for checksum")
        }

        val data = dataWithChecksum.copyOfRange(0, dataWithChecksum.size - 4)
        val providedChecksum = dataWithChecksum.copyOfRange(dataWithChecksum.size - 4, dataWithChecksum.size)

        val calculatedCrc = CRC32.compute(data)
        val calculatedChecksum = CRC32.toBytes(calculatedCrc)

        if (!providedChecksum.contentEquals(calculatedChecksum)) {
            throw InvalidChecksumException("Checksum mismatch")
        }

        return data
    }

    class InvalidBytewordsException(message: String) : IllegalArgumentException(message)
    class InvalidChecksumException(message: String) : IllegalArgumentException(message)
}
