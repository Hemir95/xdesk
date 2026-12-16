import Foundation
import CryptoKit

// Wire layout: 8-byte counter, ciphertext, 16-byte tag. Only publish authenticated bytes.
@_cdecl("xd_open")
public func openFrame(_ key: UnsafeRawPointer, _ aad: UnsafeRawPointer,
                      _ packet: UnsafeMutableRawPointer, _ count: Int) -> Int32 {
    guard count >= 24 else { return 0 }
    do {
        let nonce = try AES.GCM.Nonce(data: Data([0,0,0,1]) + Data(bytes: packet, count: 8))
        let box = try AES.GCM.SealedBox(nonce: nonce,
            ciphertext: Data(bytes: packet + 8, count: count - 24),
            tag: Data(bytes: packet + count - 16, count: 16))
        let plain = try AES.GCM.open(box, using: SymmetricKey(data: Data(bytes: key, count: 32)),
                                    authenticating: Data(bytes: aad, count: 22))
        plain.copyBytes(to: packet.assumingMemoryBound(to: UInt8.self), count: plain.count)
        return 1
    } catch { return 0 }
}
