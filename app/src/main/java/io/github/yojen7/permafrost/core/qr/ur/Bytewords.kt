// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE. Changed for Permafrost in 2026: trimmed, made strict and rewritten.

package io.github.yojen7.permafrost.core.qr.ur

import java.util.zip.CRC32

/**
 * Bytewords (BCR-2020-012) in the minimal style UR uses: each byte is the first and last letter of
 * one of 256 four-letter words, and the data is followed by its CRC-32, big-endian.
 */
internal object Bytewords {

    private const val WORDS = "ableacidalsoapexaquaarchatomauntawayaxisbackbaldbarnbeltbetabiasbluebodybragbrewbulbbuzzcalmcashcatschefcityclawcodecolacookcostcruxcurlcuspcyandarkdatadaysdelidicedietdoordowndrawdropdrumdulldutyeacheasyechoedgeepicevenexamexiteyesfactfairfernfigsfilmfishfizzflapflewfluxfoxyfreefrogfuelfundgalagamegeargemsgiftgirlglowgoodgraygrimgurugushgyrohalfhanghardhawkheathelphighhillholyhopehornhutsicedideaidleinchinkyintoirisironitemjadejazzjoinjoltjowljudojugsjumpjunkjurykeepkenokeptkeyskickkilnkingkitekiwiknoblamblavalazyleaflegsliarlimplionlistlogoloudloveluaulucklungmainmanymathmazememomenumeowmildmintmissmonknailnavyneednewsnextnoonnotenumbobeyoboeomitonyxopenovalowlspaidpartpeckplaypluspoempoolposepuffpumapurrquadquizraceramprealredorichroadrockroofrubyruinrunsrustsafesagascarsetssilkskewslotsoapsolosongstubsurfswantacotasktaxitenttiedtimetinytoiltombtoystriptunatwinuglyundouniturgeuservastveryvetovialvibeviewvisavoidvowswallwandwarmwaspwavewaxywebswhatwhenwhizwolfworkyankyawnyellyogayurtzapszerozestzinczonezoom"

    private fun first(byte: Int) = WORDS[4 * byte]
    private fun last(byte: Int) = WORDS[4 * byte + 3]

    /** The byte for each pair of lower-case letters, by (first - 'a') * 26 + (last - 'a'); -1 for none. */
    private val byteOfPair = IntArray(26 * 26) { -1 }.also { table ->
        for (b in 0 until 256) table[(first(b) - 'a') * 26 + (last(b) - 'a')] = b
    }

    fun encode(data: ByteArray): String = buildString((data.size + 4) * 2) {
        for (byte in data + checksum(data)) {
            val b = byte.toInt() and 0xFF
            append(first(b)).append(last(b))
        }
    }

    /** The data [text] holds, lower-case letters in pairs; its checksum must match. */
    fun decode(text: String): ByteArray {
        require(text.length % 2 == 0) { "Bytewords come in pairs of letters" }
        val bytes = ByteArray(text.length / 2) { i ->
            val a = text[2 * i] - 'a'
            val b = text[2 * i + 1] - 'a'
            require(a in 0 until 26 && b in 0 until 26) { "Not a byteword" }
            val byte = byteOfPair[a * 26 + b]
            require(byte >= 0) { "Not a byteword" }
            byte.toByte()
        }
        require(bytes.size >= 4) { "Bytewords too short for a checksum" }
        val data = bytes.copyOfRange(0, bytes.size - 4)
        require(checksum(data).contentEquals(bytes.copyOfRange(bytes.size - 4, bytes.size))) { "Bytewords checksum mismatch" }
        return data
    }

    private fun checksum(data: ByteArray): ByteArray {
        val crc = CRC32().apply { update(data) }.value
        return ByteArray(4) { (crc shr (24 - 8 * it)).toByte() }
    }
}
