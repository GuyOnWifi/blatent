package com.blatant.latent.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's own line-icon set. The native app draws thin, rounded outline glyphs
 * rather than Material's filled/heavy shapes, so every icon here is a stroke-only
 * path on a 24-unit grid: 1.6 stroke, round caps and joins, ~2 units of optical
 * padding. A few glyphs (play, pause, record dot, ellipsis) carry a small fill where
 * the native glyph is solid.
 *
 * All glyphs are drawn in black; `Icon(tint = ...)` recolours them like any
 * ImageVector, so call sites keep their existing tint and size.
 *
 * Geometry is original (simple primitives), not traced from any vendor symbol set.
 */
object NativeIcons {

    // ---- Record controls -------------------------------------------------

    /** Two horizontal rails with round knobs (display settings). */
    val Sliders by lazy {
        lineIcon("Sliders") {
            stroke("M4 8H13.5 M18.5 8H20 M4 16H5.5 M10.5 16H20")
            stroke(circle(16f, 8f, 2.5f))
            stroke(circle(8f, 16f, 2.5f))
        }
    }

    /** Padlock outline: rounded body and a tall arched shackle. */
    val Lock by lazy {
        lineIcon("Lock") {
            stroke(roundRect(5f, 10.5f, 14f, 10f, 2.5f))
            stroke("M8 10.5V7.5A4 4 0 0 1 16 7.5V10.5")
            stroke("M12 14.5V16.5")
        }
    }

    /** Pencil over a short underline (edit). */
    val PencilLine by lazy {
        lineIcon("PencilLine") {
            stroke("M15.3 4.7A1.9 1.9 0 0 1 18 4.7L19.3 6A1.9 1.9 0 0 1 19.3 8.7L9.5 18.5L5 19.5L6 15Z")
            stroke("M13.5 6.5L17.5 10.5")
            stroke("M13 20H20")
        }
    }

    /** Outline ring with a solid centre dot (record / start). */
    val RecordRing by lazy {
        lineIcon("RecordRing") {
            stroke(circle(12f, 12f, 8.5f))
            fill(circle(12f, 12f, 4.5f))
        }
    }

    /** Price/label tag: tilted rounded tag outline with a punched hole. */
    val Tag by lazy {
        lineIcon("Tag") {
            stroke(
                "M11.2 4.5H5.8A1.3 1.3 0 0 0 4.5 5.8V11.2C4.5 11.8 4.7 12.4 5.2 12.9L11.6 19.3" +
                    "A1.8 1.8 0 0 0 14.2 19.3L19.3 14.2A1.8 1.8 0 0 0 19.3 11.6L12.9 5.2C12.4 4.7 11.8 4.5 11.2 4.5Z"
            )
            stroke(circle(8.6f, 8.6f, 1.4f))
        }
    }

    /** Beamed pair of notes (song row). */
    val MusicNote by lazy {
        lineIcon("MusicNote") {
            stroke("M9.5 17.25V6.5L18.5 4.75V15.5")
            stroke("M9.5 10L18.5 8.25")
            stroke(circle(6.75f, 17.25f, 2.75f))
            stroke(circle(15.75f, 15.5f, 2.75f))
        }
    }

    val Close by lazy {
        lineIcon("Close") { stroke("M6.5 6.5L17.5 17.5 M17.5 6.5L6.5 17.5") }
    }

    /** Stopwatch: round face, top button, single hand, side crown. */
    val Stopwatch by lazy {
        lineIcon("Stopwatch") {
            stroke(circle(12f, 13.5f, 7.5f))
            stroke("M10 2.75H14 M12 2.75V6 M12 13.5V9.75 M17.8 7.4L19.2 6")
        }
    }

    /** Camera body with two circular arrows inside (flip camera). */
    val FlipCamera by lazy {
        lineIcon("FlipCamera") {
            stroke("M5 7.5H7.5L9 5H15L16.5 7.5H19A2 2 0 0 1 21 9.5V18A2 2 0 0 1 19 20H5A2 2 0 0 1 3 18V9.5A2 2 0 0 1 5 7.5Z")
            stroke("M8.6 13.5A3.4 3.4 0 0 1 14.6 11.3 M15.1 9.4V11.6H12.9")
            stroke("M15.4 13.5A3.4 3.4 0 0 1 9.4 15.7 M8.9 17.6V15.4H11.1")
        }
    }

    /** Two stacked cards (drafts / library). */
    val Drafts by lazy {
        lineIcon("Drafts") {
            stroke(roundRect(3.5f, 8f, 13.5f, 12.5f, 2.5f))
            stroke("M7.5 4.5H18A2.5 2.5 0 0 1 20.5 7V16.5")
        }
    }

    /** Video camera: rounded body plus a side lens wedge. */
    val Videocam by lazy {
        lineIcon("Videocam") {
            stroke(roundRect(2.75f, 6.5f, 12.75f, 11f, 2.5f))
            stroke("M15.5 10.4L19.6 7.9C20.3 7.5 21.25 8 21.25 8.8V15.2C21.25 16 20.3 16.5 19.6 16.1L15.5 13.6")
        }
    }

    val VideocamOff by lazy {
        lineIcon("VideocamOff") {
            stroke(roundRect(2.75f, 6.5f, 12.75f, 11f, 2.5f))
            stroke("M15.5 10.4L19.6 7.9C20.3 7.5 21.25 8 21.25 8.8V15.2C21.25 16 20.3 16.5 19.6 16.1L15.5 13.6")
            stroke("M3.5 3.5L20.5 20.5")
        }
    }

    val Hourglass by lazy {
        lineIcon("Hourglass") {
            stroke("M6.5 3.5H17.5 M6.5 20.5H17.5")
            stroke("M8 3.5V6.5C8 8 8.8 9.2 10 10L12 11.5L14 10C15.2 9.2 16 8 16 6.5V3.5")
            stroke("M8 20.5V17.5C8 16 8.8 14.8 10 14L12 12.5L14 14C15.2 14.8 16 16 16 17.5V20.5")
        }
    }

    /** Crescent moon (sleep / dim). */
    val Moon by lazy {
        lineIcon("Moon") { stroke("M19.8 14.6A8 8 0 1 1 9.4 4.2A6.4 6.4 0 0 0 19.8 14.6Z") }
    }

    /** Phone outline (app blocking / lock screen). */
    val Phone by lazy {
        lineIcon("Phone") {
            stroke(roundRect(6f, 2.75f, 12f, 18.5f, 3f))
            stroke("M10.5 18H13.5")
        }
    }

    val Pause by lazy {
        lineIcon("Pause") {
            fill(roundRect(6.5f, 5f, 3.6f, 14f, 1.4f))
            fill(roundRect(13.9f, 5f, 3.6f, 14f, 1.4f))
        }
    }

    val Play by lazy {
        lineIcon("Play") {
            fillStroke("M8 5.8C8 5 8.9 4.5 9.6 4.9L18.6 11.1C19.2 11.5 19.2 12.5 18.6 12.9L9.6 19.1C8.9 19.5 8 19 8 18.2Z")
        }
    }

    /** Alarm clock: face with hands and two bell ears. */
    val Alarm by lazy {
        lineIcon("Alarm") {
            stroke(circle(12f, 13f, 7.25f))
            stroke("M12 9.5V13L14.5 14.5 M4.5 6L7 3.8 M19.5 6L17 3.8")
        }
    }

    val Clock by lazy {
        lineIcon("Clock") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M12 7.5V12L15 14")
        }
    }

    // ---- Navigation ------------------------------------------------------

    val Home by lazy {
        lineIcon("Home") {
            stroke(
                "M4 10.4L11.1 4.6A1.4 1.4 0 0 1 12.9 4.6L20 10.4V18.5A2 2 0 0 1 18 20.5H15V15.5A1 1 0 0 0 14 14.5H10" +
                    "A1 1 0 0 0 9 15.5V20.5H6A2 2 0 0 1 4 18.5Z"
            )
        }
    }

    val Camera by lazy {
        lineIcon("Camera") {
            stroke("M5 7.5H7.5L9 5H15L16.5 7.5H19A2 2 0 0 1 21 9.5V18A2 2 0 0 1 19 20H5A2 2 0 0 1 3 18V9.5A2 2 0 0 1 5 7.5Z")
            stroke(circle(12f, 13.5f, 3.5f))
        }
    }

    val Person by lazy {
        lineIcon("Person") {
            stroke(circle(12f, 8f, 3.75f))
            stroke("M4.75 20.25C4.75 16.6 8 14.5 12 14.5S19.25 16.6 19.25 20.25")
        }
    }

    /** Filled house with a door cutout (selected Home tab). */
    val HomeFill by lazy {
        lineIcon("HomeFill") {
            fill("M12 3.1L20.75 10.7V20.65H14.33V14.8H9.67V20.65H3.25V10.7Z")
        }
    }

    /** Filled camera with a lens hole (Record tab). */
    val CameraFill by lazy {
        lineIcon("CameraFill") {
            fillEvenOdd(
                "M5.9 6.4H7.8C8.55 6.4 8.8 6.05 9.05 5.5C9.3 4.95 9.65 4.6 10.25 4.6H13.75" +
                    "C14.35 4.6 14.7 4.95 14.95 5.5C15.2 6.05 15.45 6.4 16.2 6.4H18.1" +
                    "C19.4 6.4 20.5 7.5 20.5 8.8V17.3C20.5 18.6 19.4 19.7 18.1 19.7H5.9" +
                    "C4.6 19.7 3.5 18.6 3.5 17.3V8.8C3.5 7.5 4.6 6.4 5.9 6.4Z" +
                    " " + circle(12f, 12.9f, 3.15f)
            )
        }
    }

    /** Filled head-and-shoulders silhouette (Profile tab). */
    val PersonFill by lazy {
        lineIcon("PersonFill") {
            fill(circle(12f, 9.5f, 5.6f))
            fill(
                "M8.2 14.6H15.8C16.15 14.6 16.45 14.8 16.65 15.1L20.25 19.05" +
                    "C20.55 19.4 20.3 19.95 19.85 19.95H4.15C3.7 19.95 3.45 19.4 3.75 19.05" +
                    "L7.35 15.1C7.55 14.8 7.85 14.6 8.2 14.6Z"
            )
        }
    }

    val Group by lazy {
        lineIcon("Group") {
            stroke(circle(9f, 8.5f, 3.25f))
            stroke("M2.75 19.5C2.75 16.4 5.5 14.5 9 14.5S15.25 16.4 15.25 19.5")
            stroke("M15.5 5.5A3.25 3.25 0 0 1 15.5 11.5 M17.5 14.7C19.7 15.3 21.25 17 21.25 19.5")
        }
    }

    // ---- Settings / friends / invites ------------------------------------

    val ChevronRight by lazy { lineIcon("ChevronRight") { stroke("M9.5 5.5L16 12L9.5 18.5") } }
    val ChevronDown by lazy { lineIcon("ChevronDown") { stroke("M5.5 9.5L12 16L18.5 9.5") } }
    val Check by lazy { lineIcon("Check") { stroke("M5 12.5L10 17.5L19 7") } }
    val Plus by lazy { lineIcon("Plus") { stroke("M12 5V19 M5 12H19") } }

    /** Round speech bubble with a small pointed tail at lower left. */
    val ChatBubble by lazy {
        lineIcon("ChatBubble") {
            stroke(
                "M12 3.4C16.42 3.4 20 7 20 11.4C20 15.8 16.42 19.4 12 19.4" +
                    "C10.9 19.4 9.8 19.2 8.8 18.8L5.3 20.4C4.75 20.65 4.15 20.25 4.25 19.65" +
                    "L4.65 17.1C4.22 15.4 4 13.5 4 11.4C4 7 7.58 3.4 12 3.4Z"
            )
        }
    }

    /** Open box with an up arrow (share). */
    val Share by lazy {
        lineIcon("Share") {
            stroke("M8.5 9.5H7A2 2 0 0 0 5 11.5V18.5A2 2 0 0 0 7 20.5H17A2 2 0 0 0 19 18.5V11.5A2 2 0 0 0 17 9.5H15.5")
            stroke("M12 3.25V14 M8.5 6.75L12 3.25L15.5 6.75")
        }
    }

    val Link by lazy {
        lineIcon("Link") {
            stroke("M10 13.5A4 4 0 0 0 16 13.9L18.6 11.3A4 4 0 0 0 12.9 5.6L11.6 6.9")
            stroke("M14 10.5A4 4 0 0 0 8 10.1L5.4 12.7A4 4 0 0 0 11.1 18.4L12.4 17.1")
        }
    }

    /** Person on a rounded card (contacts). */
    val Contacts by lazy {
        lineIcon("Contacts") {
            stroke(roundRect(3.5f, 4f, 17f, 16f, 3f))
            stroke(circle(12f, 10.25f, 2.5f))
            stroke("M7.75 17C8.3 15.2 10 14.25 12 14.25S15.7 15.2 16.25 17")
        }
    }

    val Bell by lazy {
        lineIcon("Bell") {
            stroke(
                "M12 3.3C8 3.3 5 6.2 5 10V13C5 14.5 4.4 15.6 4 16.5" +
                    "C3.7 17.3 4.2 18 5.2 18H18.8C19.8 18 20.3 17.3 20 16.5" +
                    "C19.6 15.6 19 14.5 19 13V10C19 6.2 16 3.3 12 3.3Z"
            )
            stroke("M9.5 20.8H14.5")
        }
    }

    /** Solid bell, for the "on" state of a per-friend notification toggle. */
    val BellSolid by lazy {
        lineIcon("BellSolid") {
            fillStroke(
                "M12 3.3C8 3.3 5 6.2 5 10V13C5 14.5 4.4 15.6 4 16.5" +
                    "C3.7 17.3 4.2 18 5.2 18H18.8C19.8 18 20.3 17.3 20 16.5" +
                    "C19.6 15.6 19 14.5 19 13V10C19 6.2 16 3.3 12 3.3Z"
            )
            stroke("M9.5 20.8H14.5")
        }
    }

    val Qr by lazy {
        lineIcon("Qr") {
            stroke(roundRect(4f, 4f, 6f, 6f, 1.5f))
            stroke(roundRect(14f, 4f, 6f, 6f, 1.5f))
            stroke(roundRect(4f, 14f, 6f, 6f, 1.5f))
            stroke("M14 14H16.5V16.5H14Z M19.5 14V14.01 M14 19.75H14.01 M17.5 19.75H20V17.5")
        }
    }

    val Search by lazy {
        lineIcon("Search") {
            stroke(circle(10.75f, 10.75f, 6.5f))
            stroke("M15.6 15.6L20 20")
        }
    }

    val Trash by lazy {
        lineIcon("Trash") {
            stroke("M4.5 6.5H19.5 M9.5 6.5V5A1 1 0 0 1 10.5 4H13.5A1 1 0 0 1 14.5 5V6.5")
            stroke("M6.5 6.5L7.3 18.7A1.5 1.5 0 0 0 8.8 20.1H15.2A1.5 1.5 0 0 0 16.7 18.7L17.5 6.5")
            stroke("M10 10.5V16.5 M14 10.5V16.5")
        }
    }

    val Heart by lazy {
        lineIcon("Heart") {
            stroke(
                "M12 20.4C11.2 19.8 3 15 3 9.4C3 6.4 5.35 4.3 8.3 4.3" +
                    "C9.95 4.3 11.3 5.1 12 6.45C12.7 5.1 14.05 4.3 15.7 4.3" +
                    "C18.65 4.3 21 6.4 21 9.4C21 15 12.8 19.8 12 20.4Z"
            )
        }
    }

    /** Solid heart, for the "given kudos" state. */
    val HeartFill by lazy {
        lineIcon("HeartFill") {
            fill(
                "M12 20.4C11.2 19.8 3 15 3 9.4C3 6.4 5.35 4.3 8.3 4.3" +
                    "C9.95 4.3 11.3 5.1 12 6.45C12.7 5.1 14.05 4.3 15.7 4.3" +
                    "C18.65 4.3 21 6.4 21 9.4C21 15 12.8 19.8 12 20.4Z"
            )
        }
    }

    val Globe by lazy {
        lineIcon("Globe") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M3.5 12H20.5 M12 3.5C14.3 5.9 15.4 8.7 15.4 12S14.3 18.1 12 20.5C9.7 18.1 8.6 15.3 8.6 12S9.7 5.9 12 3.5Z")
        }
    }

    val Shield by lazy {
        lineIcon("Shield") {
            stroke("M12 3.5L19 6.3V11.7C19 16 16.1 19.3 12 20.7C7.9 19.3 5 16 5 11.7V6.3Z")
            stroke("M9 12L11.2 14.2L15.2 10")
        }
    }

    val Help by lazy {
        lineIcon("Help") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M9.6 9.6A2.5 2.5 0 0 1 14.5 10.3C14.5 12 12 12.3 12 14 M12 17V17.01")
        }
    }

    val Logout by lazy {
        lineIcon("Logout") {
            stroke("M10 4.5H6.5A2 2 0 0 0 4.5 6.5V17.5A2 2 0 0 0 6.5 19.5H10")
            stroke("M10.5 12H20 M16.5 8.5L20 12L16.5 15.5")
        }
    }

    /** Thin outline paper plane tilted up-right (share / send). */
    val Send by lazy {
        lineIcon("Send") {
            stroke("M20.2 3.8L4.1 10.4Q10.2 15.7 13 20Z")
        }
    }

    /** Solid paper plane tilted up-right with a thin fold slit (header compose). */
    val SendFill by lazy {
        lineIcon("SendFill") {
            fillEvenOdd(
                "M20.3 3.7L3.2 9.2L11.5 13.4L15.8 20.9Z" +
                    " M10.84 12.45L15.44 7.75L16.36 8.65L11.76 13.35Z"
            )
        }
    }

    /** Filled speaker with a diagonal slash and separation gap (muted). */
    val VolumeOff by lazy {
        lineIcon("VolumeOff") {
            fillEvenOdd(
                SpeakerFill +
                    " M2.87 5.13L5.13 2.87L21.33 19.07L19.07 21.33Z"
            )
            stroke("M4 4L20.2 20.2")
        }
    }

    /** Filled speaker with two thin sound waves (unmuted). */
    val VolumeUp by lazy {
        lineIcon("VolumeUp") {
            fill(SpeakerFill)
            stroke("M16.5 9C18.3 10 18.3 14 16.5 15")
            stroke("M18.6 6.4C21.5 8.2 21.5 15.8 18.6 17.6")
        }
    }

    /** Four-point sparkle. */
    val Sparkle by lazy {
        lineIcon("Sparkle") {
            stroke("M12 3.5C12.6 8 14.6 10.4 19.5 12C14.6 13.6 12.6 16 12 20.5C11.4 16 9.4 13.6 4.5 12C9.4 10.4 11.4 8 12 3.5Z")
        }
    }

    val Flame by lazy {
        lineIcon("Flame") {
            stroke("M12 20.5C8.4 20.5 6 18.1 6 14.8C6 11.4 8.6 9.8 9.4 6.5C11 7.5 12 9.1 12.2 10.6C13.1 9.8 13.6 8.7 13.6 7.2C16.2 9 18 11.8 18 14.8C18 18.1 15.6 20.5 12 20.5Z")
        }
    }

    val Block by lazy {
        lineIcon("Block") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M6 6L18 18")
        }
    }

    /** Circle with a bar (do not disturb). */
    val MinusCircle by lazy {
        lineIcon("MinusCircle") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M8 12H16")
        }
    }

    val At by lazy {
        lineIcon("At") {
            stroke(circle(12f, 12f, 3.5f))
            stroke("M15.5 12V13.3A2.5 2.5 0 0 0 20.5 13.3V12A8.5 8.5 0 1 0 17.1 18.8")
        }
    }

    val Hash by lazy { lineIcon("Hash") { stroke("M9.75 4L8.25 20 M15.75 4L14.25 20 M4.5 9H19.5 M4.5 15H19.5") } }

    val MoreHoriz by lazy {
        lineIcon("MoreHoriz") {
            fill(circle(6f, 12f, 1.5f))
            fill(circle(12f, 12f, 1.5f))
            fill(circle(18f, 12f, 1.5f))
        }
    }

    val Document by lazy {
        lineIcon("Document") {
            stroke("M14 3.5H7A2 2 0 0 0 5 5.5V18.5A2 2 0 0 0 7 20.5H17A2 2 0 0 0 19 18.5V8.5Z M14 3.5V8.5H19")
            stroke("M8.5 13H15.5 M8.5 16.5H13")
        }
    }

    val OpenInNew by lazy {
        lineIcon("OpenInNew") {
            stroke("M13.5 4.5H19.5V10.5 M19.5 4.5L11 13")
            stroke("M17.5 14V18A2 2 0 0 1 15.5 20H6A2 2 0 0 1 4 18V8.5A2 2 0 0 1 6 6.5H10")
        }
    }

    val SwapVert by lazy {
        lineIcon("SwapVert") {
            stroke("M8 4V19.5 M4.5 7.5L8 4L11.5 7.5 M16 20V4.5 M12.5 16.5L16 20L19.5 16.5")
        }
    }

    val Smile by lazy {
        lineIcon("Smile") {
            stroke(circle(12f, 12f, 8.5f))
            stroke("M8.5 14.25C9.3 15.6 10.6 16.25 12 16.25S14.7 15.6 15.5 14.25 M9.25 9.75V10 M14.75 9.75V10")
        }
    }

    val Sun by lazy {
        lineIcon("Sun") {
            stroke(circle(12f, 12f, 3.75f))
            stroke(
                "M12 3.5V5 M12 19V20.5 M3.5 12H5 M19 12H20.5 M6 6L7 7 M17 17L18 18 M6 18L7 17 M17 7L18 6"
            )
        }
    }

    val Undo by lazy {
        lineIcon("Undo") { stroke("M9 14L4.5 9.5L9 5 M4.5 9.5H15A4.5 4.5 0 0 1 15 18.5H11") }
    }

    val Scissors by lazy {
        lineIcon("Scissors") {
            stroke(circle(6.5f, 7f, 2.5f))
            stroke(circle(6.5f, 17f, 2.5f))
            stroke("M8.6 8.4L19.5 18.5 M8.6 15.6L19.5 5.5")
        }
    }

    val TextFields by lazy {
        lineIcon("TextFields") { stroke("M4.5 7V5H15.5V7 M10 5V19 M8 19H12 M13.5 12H20 M16.75 12V19") }
    }

    val EyeOff by lazy {
        lineIcon("EyeOff") {
            stroke("M3.5 12S6.5 6 12 6S20.5 12 20.5 12S17.5 18 12 18S3.5 12 3.5 12Z")
            stroke(circle(12f, 12f, 2.5f))
            stroke("M4 4L20 20")
        }
    }

    // ---- builder ---------------------------------------------------------

    private const val StrokeWidth = 1.6f

    private class Scope(val b: ImageVector.Builder) {
        fun stroke(d: String) {
            b.addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = StrokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }

        fun fill(d: String) {
            b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
        }

        /** Fill with even-odd winding so a second subpath punches a hole. */
        fun fillEvenOdd(d: String) {
            b.addPath(
                pathData = addPathNodes(d),
                pathFillType = PathFillType.EvenOdd,
                fill = SolidColor(Color.Black),
            )
        }

        /** Solid shape with a rounded stroke outline, for softly-cornered fills. */
        fun fillStroke(d: String) {
            b.addPath(
                pathData = addPathNodes(d),
                fill = SolidColor(Color.Black),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = StrokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }

    private fun lineIcon(name: String, block: Scope.() -> Unit): ImageVector {
        val b = ImageVector.Builder(
            name = "Native.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        Scope(b).block()
        return b.build()
    }

    private const val SpeakerFill =
        "M4.2 9.5H6.9C7.4 9.5 7.8 9.25 8.15 8.9L11.6 5.05C12.4 4.2 13.8 4.75 13.8 5.9V17.6" +
            "C13.8 18.75 12.4 19.3 11.6 18.45L8.15 14.6C7.8 14.25 7.4 14 6.9 14H4.2" +
            "C3.5 14 2.95 13.45 2.95 12.75V10.75C2.95 10.05 3.5 9.5 4.2 9.5Z"

    private fun circle(cx: Float, cy: Float, r: Float): String =
        "M${cx - r} ${cy}A$r $r 0 1 0 ${cx + r} ${cy}A$r $r 0 1 0 ${cx - r} ${cy}Z"

    private fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float): String {
        val x2 = x + w
        val y2 = y + h
        return "M${x + r} ${y}H${x2 - r}A$r $r 0 0 1 $x2 ${y + r}V${y2 - r}A$r $r 0 0 1 ${x2 - r} ${y2}" +
            "H${x + r}A$r $r 0 0 1 $x ${y2 - r}V${y + r}A$r $r 0 0 1 ${x + r} ${y}Z"
    }
}
