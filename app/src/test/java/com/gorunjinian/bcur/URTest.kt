// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/URTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.
// Trimmed with the code it tests: parts past seqLen (testEncode's 10 to 20, and every part of
// testMultipartUR, which starts at 101) come from TestUtils.fountainPart, and a decoded UR is compared
// by its type and CBOR, since UR has no equals.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainEncoder
import org.junit.Test
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class URTest {
    @Test
    fun testSinglePartUR() {
        val ur = TestUtils.makeMessageUR(50, "Wolf")
        val encoded = UREncoder.encode(ur)
        assertEquals(
            "ur:bytes/hdeymejtswhhylkepmykhhtsytsnoyoyaxaedsuttydmmhhpktpmsrjtgwdpfnsboxgwlbaawzuefywkdplrsrjynbvygabwjldapfcsdwkbrkch",
            encoded
        )
    }

    @Test
    fun testEncode() {
        val ur = TestUtils.makeMessageUR(256, "Wolf")
        val urEncoder = UREncoder(ur, 30, 10)
        val fountain = FountainEncoder(ur.cborData, 30, 10)
        val parts = (0 until 9).map { urEncoder.nextPart() } +
            (10L..20L).map { TestUtils.urPart("bytes", TestUtils.fountainPart(fountain, it)) }
        val expected = listOf(
            "ur:bytes/1-9/lpadascfadaxcywenbpljkhdcahkadaemejtswhhylkepmykhhtsytsnoyoyaxaedsuttydmmhhpktpmsrjtdkgslpgh",
            "ur:bytes/2-9/lpaoascfadaxcywenbpljkhdcagwdpfnsboxgwlbaawzuefywkdplrsrjynbvygabwjldapfcsgmghhkhstlrdcxaefz",
            "ur:bytes/3-9/lpaxascfadaxcywenbpljkhdcahelbknlkuejnbadmssfhfrdpsbiegecpasvssovlgeykssjykklronvsjksopdzmol",
            "ur:bytes/4-9/lpaaascfadaxcywenbpljkhdcasotkhemthydawydtaxneurlkosgwcekonertkbrlwmplssjtammdplolsbrdzcrtas",
            "ur:bytes/5-9/lpahascfadaxcywenbpljkhdcatbbdfmssrkzmcwnezelennjpfzbgmuktrhtejscktelgfpdlrkfyfwdajldejokbwf",
            "ur:bytes/6-9/lpamascfadaxcywenbpljkhdcackjlhkhybssklbwefectpfnbbectrljectpavyrolkzczcpkmwidmwoxkilghdsowp",
            "ur:bytes/7-9/lpatascfadaxcywenbpljkhdcavszmwnjkwtclrtvaynhpahrtoxmwvwatmedibkaegdosftvandiodagdhthtrlnnhy",
            "ur:bytes/8-9/lpayascfadaxcywenbpljkhdcadmsponkkbbhgsoltjntegepmttmoonftnbuoiyrehfrtsabzsttorodklubbuyaetk",
            "ur:bytes/9-9/lpasascfadaxcywenbpljkhdcajskecpmdckihdyhphfotjojtfmlnwmadspaxrkytbztpbauotbgtgtaeaevtgavtny",
            "ur:bytes/10-9/lpbkascfadaxcywenbpljkhdcahkadaemejtswhhylkepmykhhtsytsnoyoyaxaedsuttydmmhhpktpmsrjtwdkiplzs",
            "ur:bytes/11-9/lpbdascfadaxcywenbpljkhdcahelbknlkuejnbadmssfhfrdpsbiegecpasvssovlgeykssjykklronvsjkvetiiapk",
            "ur:bytes/12-9/lpbnascfadaxcywenbpljkhdcarllaluzmdmgstospeyiefmwejlwtpedamktksrvlcygmzemovovllarodtmtbnptrs",
            "ur:bytes/13-9/lpbtascfadaxcywenbpljkhdcamtkgtpknghchchyketwsvwgwfdhpgmgtylctotzopdrpayoschcmhplffziachrfgd",
            "ur:bytes/14-9/lpbaascfadaxcywenbpljkhdcapazewnvonnvdnsbyleynwtnsjkjndeoldydkbkdslgjkbbkortbelomueekgvstegt",
            "ur:bytes/15-9/lpbsascfadaxcywenbpljkhdcaynmhpddpzmversbdqdfyrehnqzlugmjzmnmtwmrouohtstgsbsahpawkditkckynwt",
            "ur:bytes/16-9/lpbeascfadaxcywenbpljkhdcawygekobamwtlihsnpalnsghenskkiynthdzotsimtojetprsttmukirlrsbtamjtpd",
            "ur:bytes/17-9/lpbyascfadaxcywenbpljkhdcamklgftaxykpewyrtqzhydntpnytyisincxmhtbceaykolduortotiaiaiafhiaoyce",
            "ur:bytes/18-9/lpbgascfadaxcywenbpljkhdcahkadaemejtswhhylkepmykhhtsytsnoyoyaxaedsuttydmmhhpktpmsrjtntwkbkwy",
            "ur:bytes/19-9/lpbwascfadaxcywenbpljkhdcadekicpaajootjzpsdrbalpeywllbdsnbinaerkurspbncxgslgftvtsrjtksplcpeo",
            "ur:bytes/20-9/lpbbascfadaxcywenbpljkhdcayapmrleeleaxpasfrtrdkncffwjyjzgyetdmlewtkpktgllepfrltataztksmhkbot"
        )
        assertEquals(expected, parts)
    }

    @Test
    fun testMultipartUR() {
        val ur = TestUtils.makeMessageUR(32767, "Wolf")
        val fountain = FountainEncoder(ur.cborData, 1000, 10)
        val urDecoder = URDecoder()

        var seqNum = 100L
        do {
            val part = TestUtils.urPart("bytes", TestUtils.fountainPart(fountain, ++seqNum))
            urDecoder.receivePart(part)
        } while (urDecoder.result == null)

        assertEquals(ResultType.SUCCESS, urDecoder.result!!.type)
        val decodedUR = urDecoder.result!!.ur!!
        assertEquals(ur.type, decodedUR.type)
        assertArrayEquals(ur.cborData, decodedUR.cborData)
    }

    @Test
    fun testDuplicateDecode() {
        val parts = listOf(
            "ur:bytes/1-9/lpadascfadaxcywenbpljkhdcahkadaemejtswhhylkepmykhhtsytsnoyoyaxaedsuttydmmhhpktpmsrjtdkgslpgh",
            "ur:bytes/2-9/lpaoascfadaxcywenbpljkhdcagwdpfnsboxgwlbaawzuefywkdplrsrjynbvygabwjldapfcsgmghhkhstlrdcxaefz",
            "ur:bytes/3-9/lpaxascfadaxcywenbpljkhdcahelbknlkuejnbadmssfhfrdpsbiegecpasvssovlgeykssjykklronvsjksopdzmol"
        )

        val urDecoder = URDecoder()
        assertEquals(0, urDecoder.processedPartsCount)
        urDecoder.receivePart(parts[0])
        assertEquals(1, urDecoder.processedPartsCount)
        urDecoder.receivePart(parts[0])
        assertEquals(1, urDecoder.processedPartsCount)
        urDecoder.receivePart(parts[1])
        assertEquals(2, urDecoder.processedPartsCount)
        urDecoder.receivePart(parts[0])
        assertEquals(2, urDecoder.processedPartsCount)
        urDecoder.receivePart(parts[2])
        assertEquals(3, urDecoder.processedPartsCount)
    }
}
