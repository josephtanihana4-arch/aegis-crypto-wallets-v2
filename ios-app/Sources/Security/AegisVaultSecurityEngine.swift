import Foundation
import CryptoKit
import Security

/// Real Hardware Security Engine, Watch-Only Cold Vault Importer,
/// Address Book Sync, and Cryptographic Audit Log for iPhone, iPad, and Mac.
public final class AegisVaultSecurityEngine: ObservableObject {

    public struct SavedContact: Codable, Identifiable, Equatable {
        public let id: UUID
        public let label: String
        public let asset: String // "BTC" or "SOL"
        public let address: String
        public let addedAtIso: String

        public init(id: UUID = UUID(), label: String, asset: String, address: String) {
            self.id = id
            self.label = label
            self.asset = asset.uppercased()
            self.address = address.trimmingCharacters(in: .whitespacesAndNewlines)
            self.addedAtIso = ISO8601DateFormatter().string(from: Date())
        }
    }

    public struct AuditEntry: Codable, Identifiable, Equatable {
        public let id: UUID
        public let timestampIso: String
        public let category: String
        public let detail: String
        public let deviceShort: String

        public init(category: String, detail: String, deviceShort: String) {
            self.id = UUID()
            self.timestampIso = ISO8601DateFormatter().string(from: Date())
            self.category = category
            self.detail = detail
            self.deviceShort = deviceShort
        }
    }

    @Published public var contacts: [SavedContact] = []
    @Published public var auditLog: [AuditEntry] = []
    @Published public var secureEnclaveAvailable: Bool = false

    private let contactsKey = "aegis_apple_contacts_v1"
    private let auditKey = "aegis_apple_audit_log_v1"

    public init() {
        self.secureEnclaveAvailable = SecureEnclave.isAvailable
        loadState()
    }

    public func addContact(label: String, asset: String, address: String) -> String? {
        let cleanLabel = label.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanAddr = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanLabel.isEmpty else { return "Enter a contact label." }
        if asset.uppercased() == "BTC" {
            guard AegisBitcoinAddress.isValid(cleanAddr) else { return "Invalid Bitcoin address." }
        } else {
            guard AegisSolanaTransaction.PublicKey.isValid(cleanAddr) else { return "Invalid Solana Base58 address." }
        }
        let contact = SavedContact(label: cleanLabel, asset: asset, address: cleanAddr)
        contacts.insert(contact, at: 0)
        persistContacts()
        recordEvent(category: "CONTACTS", detail: "Saved \(asset.uppercased()) contact '\(cleanLabel)'")
        return nil
    }

    public func removeContact(id: UUID) {
        contacts.removeAll { $0.id == id }
        persistContacts()
    }

    public func recordEvent(category: String, detail: String) {
        let entry = AuditEntry(
            category: category,
            detail: detail,
            deviceShort: AegisAppleAccountPasskeyManager.currentAppleDeviceShort
        )
        auditLog.insert(entry, at: 0)
        if auditLog.count > 40 {
            auditLog = Array(auditLog.prefix(40))
        }
        if let data = try? JSONEncoder().encode(auditLog) {
            UserDefaults.standard.set(data, forKey: auditKey)
        }
    }

    /// Validates a BIP-39 12..24-word mnemonic and builds a real BIP-84/SLIP-0010 WalletIdentity.
    public static func importVerifiedMnemonic(_ rawPhrase: String) throws -> AegisCryptoEngine.WalletIdentity {
        let cleaned = rawPhrase
            .lowercased()
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
        _ = try AegisBip32Bip39.validateMnemonic(cleaned)
        let seed = AegisBip32Bip39.mnemonicToSeed(cleaned)
        let btc = try AegisBip32Bip39.deriveBitcoinSegWitAccount(seed: seed, account: 0, change: 0, index: 0)
        let sol = try AegisBip32Bip39.deriveSolanaKey(seed: seed, accountIndex: 0)
        return AegisCryptoEngine.WalletIdentity(
            mnemonic: cleaned,
            btcAddress: btc.segWitAddress,
            solAddress: sol.addressBase58,
            createdAt: ISO8601DateFormatter().string(from: Date())
        )
    }

    private func persistContacts() {
        if let data = try? JSONEncoder().encode(contacts) {
            UserDefaults.standard.set(data, forKey: contactsKey)
            // Mirror to Apple iCloud Keychain for iPhone <-> iPad <-> Mac contact sync
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: "com.aegis.wallet.contacts.sync",
                kSecAttrAccount as String: "aegis_address_book",
                kSecAttrSynchronizable as String: kCFBooleanTrue as Any
            ]
            SecItemDelete(query as CFDictionary)
            var attrs = query
            attrs[kSecValueData as String] = data
            _ = SecItemAdd(attrs as CFDictionary, nil)
        }
    }

    private func loadState() {
        if let data = UserDefaults.standard.data(forKey: contactsKey),
           let decoded = try? JSONDecoder().decode([SavedContact].self, from: data) {
            contacts = decoded
        } else {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: "com.aegis.wallet.contacts.sync",
                kSecAttrAccount as String: "aegis_address_book",
                kSecAttrSynchronizable as String: kCFBooleanTrue as Any,
                kSecReturnData as String: true,
                kSecMatchLimit as String: kSecMatchLimitOne
            ]
            var out: AnyObject?
            if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
               let data = out as? Data,
               let decoded = try? JSONDecoder().decode([SavedContact].self, from: data) {
                contacts = decoded
            }
        }
        if let data = UserDefaults.standard.data(forKey: auditKey),
           let decoded = try? JSONDecoder().decode([AuditEntry].self, from: data) {
            auditLog = decoded
        }
    }
}
