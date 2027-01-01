import Foundation

/// Bitcoin Mainnet & Testnet address classifier, validator, and ScriptPubKey encoder/decoder
/// supporting P2WPKH (bc1q), P2WSH (bc1q 62-char), P2TR (bc1p), P2PKH (1...), and P2SH (3...).
public enum AegisBitcoinAddress {

    public enum Network: String, Codable, Equatable {
        case mainnet
        case testnet

        public var bech32Hrp: String { self == .mainnet ? "bc" : "tb" }
        public var p2pkhVersion: UInt8 { self == .mainnet ? 0x00 : 0x6F }
        public var p2shVersion: UInt8 { self == .mainnet ? 0x05 : 0xC4 }
    }

    public enum ScriptType: String, Codable, Equatable {
        case p2wpkh = "P2WPKH (Native SegWit v0)"
        case p2wsh  = "P2WSH (SegWit Script v0)"
        case p2tr   = "P2TR (Taproot SegWit v1)"
        case p2pkh  = "P2PKH (Legacy)"
        case p2sh   = "P2SH (Script Hash)"

        /// Standard Bitcoin Core dust threshold in satoshis at 3 sat/vB relay fee.
        public var dustLimitSatoshis: UInt64 {
            switch self {
            case .p2wpkh: return 294
            case .p2wsh:  return 330
            case .p2tr:   return 330
            case .p2pkh:  return 546
            case .p2sh:   return 540
            }
        }

        /// Output serialized byte size for accurate virtual-size (vsize) estimation.
        public var outputVBytes: Int {
            switch self {
            case .p2wpkh: return 31
            case .p2wsh:  return 43
            case .p2tr:   return 43
            case .p2pkh:  return 34
            case .p2sh:   return 32
            }
        }
    }

    public struct ParsedAddress: Equatable {
        public let raw: String
        public let network: Network
        public let scriptType: ScriptType
        public let programOrHash: Data
        public let scriptPubKey: Data
    }

    public enum AddressError: Error, LocalizedError, Equatable {
        case emptyAddress
        case unsupportedAddressFormat(String)
        case invalidChecksum
        case invalidPayloadLength(Int)

        public var errorDescription: String? {
            switch self {
            case .emptyAddress: return "Bitcoin address cannot be empty."
            case .unsupportedAddressFormat(let a): return "Unsupported Bitcoin address format: \(a)."
            case .invalidChecksum: return "Invalid Bitcoin address checksum."
            case .invalidPayloadLength(let n): return "Invalid Bitcoin address hash length (\(n) bytes)."
            }
        }
    }

    public static func p2wpkhAddress(publicKey33: Data, network: Network = .mainnet) throws -> String {
        let h160 = AegisHashUtils.hash160(publicKey33)
        return try AegisBech32.encodeSegWit(hrp: network.bech32Hrp, witnessVersion: 0, witnessProgram: h160)
    }

    public static func p2pkhAddress(publicKey33: Data, network: Network = .mainnet) -> String {
        let h160 = AegisHashUtils.hash160(publicKey33)
        return AegisHashUtils.base58CheckEncode(version: network.p2pkhVersion, payload: h160)
    }

    public static func parse(_ address: String) throws -> ParsedAddress {
        let clean = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { throw AddressError.emptyAddress }

        let lower = clean.lowercased()
        if lower.hasPrefix("bc1") || lower.hasPrefix("tb1") {
            let decoded = try AegisBech32.decodeSegWit(clean)
            let net: Network = decoded.hrp == "bc" ? .mainnet : .testnet
            let type: ScriptType
            var script = Data()
            if decoded.witnessVersion == 0 && decoded.witnessProgram.count == 20 {
                type = .p2wpkh
                script.append(0x00)
                script.append(0x14)
                script.append(decoded.witnessProgram)
            } else if decoded.witnessVersion == 0 && decoded.witnessProgram.count == 32 {
                type = .p2wsh
                script.append(0x00)
                script.append(0x20)
                script.append(decoded.witnessProgram)
            } else if decoded.witnessVersion == 1 && decoded.witnessProgram.count == 32 {
                type = .p2tr
                script.append(0x51)
                script.append(0x20)
                script.append(decoded.witnessProgram)
            } else {
                throw AddressError.unsupportedAddressFormat(clean)
            }
            return ParsedAddress(
                raw: clean,
                network: net,
                scriptType: type,
                programOrHash: decoded.witnessProgram,
                scriptPubKey: script
            )
        }

        guard let decoded = AegisHashUtils.base58CheckDecode(clean) else {
            throw AddressError.invalidChecksum
        }
        guard decoded.count == 21 else {
            throw AddressError.invalidPayloadLength(decoded.count)
        }
        let version = decoded[0]
        let hash20 = Data(decoded[1..<21])

        switch version {
        case 0x00, 0x6F:
            let net: Network = (version == 0x00) ? .mainnet : .testnet
            var script = Data([0x76, 0xA9, 0x14])
            script.append(hash20)
            script.append(contentsOf: [0x88, 0xAC])
            return ParsedAddress(raw: clean, network: net, scriptType: .p2pkh, programOrHash: hash20, scriptPubKey: script)

        case 0x05, 0xC4:
            let net: Network = (version == 0x05) ? .mainnet : .testnet
            var script = Data([0xA9, 0x14])
            script.append(hash20)
            script.append(0x87)
            return ParsedAddress(raw: clean, network: net, scriptType: .p2sh, programOrHash: hash20, scriptPubKey: script)

        default:
            throw AddressError.unsupportedAddressFormat(clean)
        }
    }

    public static func isValid(_ address: String, network: Network? = nil) -> Bool {
        guard let parsed = try? parse(address) else { return false }
        if let expectedNet = network {
            return parsed.network == expectedNet
        }
        return true
    }

    public static func decodeScriptPubKey(_ script: Data, network: Network = .mainnet) -> String? {
        // P2WPKH: OP_0 PUSH20 <20-byte-hash>
        if script.count == 22 && script[0] == 0x00 && script[1] == 0x14 {
            return try? AegisBech32.encodeSegWit(hrp: network.bech32Hrp, witnessVersion: 0, witnessProgram: Data(script[2..<22]))
        }
        // P2WSH: OP_0 PUSH32 <32-byte-hash>
        if script.count == 34 && script[0] == 0x00 && script[1] == 0x20 {
            return try? AegisBech32.encodeSegWit(hrp: network.bech32Hrp, witnessVersion: 0, witnessProgram: Data(script[2..<34]))
        }
        // P2TR: OP_1 PUSH32 <32-byte-xonly-key>
        if script.count == 34 && script[0] == 0x51 && script[1] == 0x20 {
            return try? AegisBech32.encodeSegWit(hrp: network.bech32Hrp, witnessVersion: 1, witnessProgram: Data(script[2..<34]))
        }
        // P2PKH: OP_DUP OP_HASH160 PUSH20 <20> OP_EQUALVERIFY OP_CHECKSIG
        if script.count == 25 && script[0] == 0x76 && script[1] == 0xA9 && script[2] == 0x14 && script[23] == 0x88 && script[24] == 0xAC {
            return AegisHashUtils.base58CheckEncode(version: network.p2pkhVersion, payload: Data(script[3..<23]))
        }
        // P2SH: OP_HASH160 PUSH20 <20> OP_EQUAL
        if script.count == 23 && script[0] == 0xA9 && script[1] == 0x14 && script[22] == 0x87 {
            return AegisHashUtils.base58CheckEncode(version: network.p2shVersion, payload: Data(script[2..<22]))
        }
        return nil
    }
}
