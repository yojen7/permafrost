// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: moved to io.github.yojen7.permafrost.btc; see ABSORBED.md

package io.github.yojen7.permafrost.btc.io

import io.github.yojen7.permafrost.btc.ByteVector

public interface Output {
    public fun write(buffer: ByteArray, offset: Int = 0, count: Int = buffer.size)
    public fun write(buffer: ByteVector): Unit = write(buffer.bytes, buffer.offset, buffer.size())
    public fun write(byteValue: Int)
}
