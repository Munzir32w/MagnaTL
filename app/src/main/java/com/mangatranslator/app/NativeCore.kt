package com.mangatranslator.app

object NativeCore {
    init { System.loadLibrary("manga_core") }

    /** boxes = [left, top, right, bottom, ...]. Returns null for invalid size. */
    external fun buildMask(width: Int, height: Int, boxes: IntArray, padding: Int): ByteArray?
}
