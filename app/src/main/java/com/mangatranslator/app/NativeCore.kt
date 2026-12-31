package com.mangatranslator.app

object NativeCore {
    init { System.loadLibrary("manga_core") }

    /** boxes = [left, top, right, bottom, ...]. Returns null for invalid size. */
    /** Erases text on a plain background in place. False if the background is too complex. */
    external fun cleanRegion(pixels: IntArray, width: Int, height: Int): Boolean

    external fun buildMask(width: Int, height: Int, boxes: IntArray, padding: Int): ByteArray?

    /** Bounds [l, t, r, b] of the white bubble around box, or null if there is none. */
    external fun findBubble(gray: ByteArray, width: Int, height: Int, box: IntArray): IntArray?
}
