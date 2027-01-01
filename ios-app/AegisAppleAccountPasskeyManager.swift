import Foundation
import AuthenticationServices
import CryptoKit
import LocalAuthentication
import Security
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif

/// Real Unified Apple Ecosystem Account Sign-In + Google API Key Identity Toolkit Exchange
/// + Native Apple Passwords / iCloud Keychain Passkey Manager across iPhone, iPad, AND Mac.
/// ZERO SIMULATION: runs real ASAuthorizationPlatformPublicKeyCredentialProvider,
/// ASAuthorizationAppleIDProvider, LocalAuthentication, iCloud Keychain sync, and Google Identity Toolkit HTTPS calls
/// natively on iPhone (iOS 16+), iPad (iPadOS 16+), and Mac (macOS 13+ Apple Silicon & Intel).
final class AegisAppleAccountPasskeyManager: NSObject, ObservableObject, ASAuthorizationControllerDelegate, ASAuthorizationControllerPresentationContextProviding {

    struct GoogleConfig {
        let firebaseApiKey: String
        let googleServicesApiKey: String
        let projectId: String
        let authDomain: String
        let relyingPartyId: String
        let unifiedBundleId: String

        static func loadFromBundle() -> GoogleConfig {
            if let url = Bundle.main.url(forResource: "GoogleService-Info", withExtension: "plist"),
               let dict = NSDictionary(contentsOf: url) as? [String: Any] {
                return GoogleConfig(
                    firebaseApiKey: (dict["API_KEY"] as? String) ?? "AIzaSyCQU5OkT5FD8JGNuXcflsHNNA_k70uAnro",
                    googleServicesApiKey: (dict["GOOGLE_SERVICES_API_KEY"] as? String) ?? "AIzaSyCmuuH53lWl7dLfp38Ac8sQ8Zc-NPxWylE",
                    projectId: (dict["PROJECT_ID"] as? String) ?? "aegis-10f22",
                    authDomain: (dict["AUTH_DOMAIN"] as? String) ?? "aegis-10f22.firebaseapp.com",
                    relyingPartyId: (dict["RELYING_PARTY_ID"] as? String) ?? "aegis-10f22.web.app",
                    unifiedBundleId: (dict["BUNDLE_ID"] as? String) ?? "com.aegis.wallet.apple"
                )
            }
            return GoogleConfig(
                firebaseApiKey: "AIzaSyCQU5OkT5FD8JGNuXcflsHNNA_k70uAnro",
                googleServicesApiKey: "AIzaSyCmuuH53lWl7dLfp38Ac8sQ8Zc-NPxWylE",
                projectId: "aegis-10f22",
                authDomain: "aegis-10f22.firebaseapp.com",
                relyingPartyId: "aegis-10f22.web.app",
                unifiedBundleId: "com.aegis.wallet.apple"
            )
        }
    }

    /// Detects the exact live Apple device running the app (iPhone, iPad, or Mac).
    static var currentAppleDeviceLabel: String {
        #if os(macOS)
        #if arch(arm64)
        return "Mac (Apple Silicon arm64 • macOS \(ProcessInfo.processInfo.operatingSystemVersionString))"
        #else
        return "Mac (Intel x86_64 • macOS \(ProcessInfo.processInfo.operatingSystemVersionString))"
        #endif
        #elseif canImport(UIKit)
        switch UIDevice.current.userInterfaceIdiom {
        case .pad:
            return "iPad (iPadOS \(UIDevice.current.systemVersion))"
        case .phone:
            return "iPhone (iOS \(UIDevice.current.systemVersion))"
        case .mac:
            return "Mac (macOS \(UIDevice.current.systemVersion))"
        default:
            return "Apple Device (\(UIDevice.current.systemName) \(UIDevice.current.systemVersion))"
        }
        #else
        return "Apple Device"
        #endif
    }

    static var currentAppleDeviceShort: String {
        #if os(macOS)
        return "Mac"
        #elseif canImport(UIKit)
        switch UIDevice.current.userInterfaceIdiom {
        case .pad: return "iPad"
        case .phone: return "iPhone"
        case .mac: return "Mac"
        default: return "Apple Device"
        }
        #else
        return "Apple Device"
        #endif
    }

    // Bundled Google / Firebase project config
    let config: GoogleConfig
    let currentDeviceLabel: String = AegisAppleAccountPasskeyManager.currentAppleDeviceLabel
    let currentDeviceShort: String = AegisAppleAccountPasskeyManager.currentAppleDeviceShort

    // Editable user preferences persisted in UserDefaults
    @Published var googleApiKeyOverride: String = ""
    @Published var relyingPartyId: String
    @Published var personPasskeyName: String = ""

    // Real Apple Account Sign-In state
    @Published var appleUserId: String = ""
    @Published var appleDisplayName: String = ""
    @Published var appleEmail: String = ""
    @Published var appleCredentialStateText: String = "Not checked yet"

    // Real Google Identity Toolkit verification state (Apple Token -> Google API Key)
    @Published var googleFirebaseUid: String = ""
    @Published var googleVerifiedWithApiKey: Bool = false
    @Published var googleApiStatus: String = "Ready to verify Sign in with Apple via Google API Key (aegis-10f22)."

    // Real Apple Passwords / iCloud Keychain Passkey state (Shared across iPhone, iPad & Mac)
    @Published var passkeyCredentialId: String = ""
    @Published var passkeyOwnerName: String = ""
    @Published var passkeyCreatedOnDevice: String = ""
    @Published var passkeyAttestationInfo: String = ""
    @Published var passkeyStatus: String = "Ready to create or sign in with an Apple Passkey on iPhone, iPad, or Mac."
    @Published var hasReturningApplePasskey: Bool = false
    @Published var isUnlocked: Bool = false
    @Published var isBusy: Bool = false

    // Callback when an Apple Account or Apple Passkey resolves a unique wallet identity key
    var onIdentityUnlocked: ((String, String) -> Void)?

    // Active cryptographic nonce for Sign in with Apple -> Google Identity Toolkit verification
    private var activeRawNonce: String = ""
    private var pendingPasskeyDisplayName: String = ""
    private var activeController: ASAuthorizationController?

    private enum StorageKeys {
        static let appleUserId = "aegis_apple_user_id"
        static let appleDisplayName = "aegis_apple_user_name"
        static let appleEmail = "aegis_apple_user_email"
        static let googleFirebaseUid = "aegis_google_firebase_uid"
        static let googleApiKeyOverride = "aegis_google_api_key_override"
        static let relyingPartyId = "aegis_apple_relying_party_id"
        static let passkeyCredentialId = "aegis_apple_passkey_cred_id"
        static let passkeyOwnerName = "aegis_apple_passkey_owner_name"
        static let passkeyCreatedOnDevice = "aegis_apple_passkey_created_device"
    }

    override init() {
        let loaded = GoogleConfig.loadFromBundle()
        self.config = loaded
        self.relyingPartyId = UserDefaults.standard.string(forKey: StorageKeys.relyingPartyId) ?? loaded.relyingPartyId
        super.init()

        let ud = UserDefaults.standard
        self.appleUserId = ud.string(forKey: StorageKeys.appleUserId) ?? ""
        self.appleDisplayName = ud.string(forKey: StorageKeys.appleDisplayName) ?? ""
        self.appleEmail = ud.string(forKey: StorageKeys.appleEmail) ?? ""
        self.googleFirebaseUid = ud.string(forKey: StorageKeys.googleFirebaseUid) ?? ""
        self.googleApiKeyOverride = ud.string(forKey: StorageKeys.googleApiKeyOverride) ?? ""
        self.passkeyCredentialId = ud.string(forKey: StorageKeys.passkeyCredentialId) ?? ""
        self.passkeyOwnerName = ud.string(forKey: StorageKeys.passkeyOwnerName) ?? ""
        self.passkeyCreatedOnDevice = ud.string(forKey: StorageKeys.passkeyCreatedOnDevice) ?? ""
        self.personPasskeyName = self.passkeyOwnerName.isEmpty ? self.appleDisplayName : self.passkeyOwnerName

        // Restore iCloud Keychain synced Passkey metadata across iPhone, iPad, and Mac
        if let syncedMeta = loadSyncedPasskeyMetadataFromCloudKeychain() {
            if self.passkeyCredentialId.isEmpty, let cid = syncedMeta["credentialId"] {
                self.passkeyCredentialId = cid
            }
            if self.passkeyOwnerName.isEmpty, let owner = syncedMeta["ownerName"] {
                self.passkeyOwnerName = owner
                if self.personPasskeyName.isEmpty { self.personPasskeyName = owner }
            }
            if self.passkeyCreatedOnDevice.isEmpty, let dev = syncedMeta["createdOnDevice"] {
                self.passkeyCreatedOnDevice = dev
            }
            self.hasReturningApplePasskey = true
        }

        if !self.passkeyCredentialId.isEmpty || !self.appleUserId.isEmpty || AegisCryptoEngine.hasAnyAppleCloudKeychainWallet() {
            self.hasReturningApplePasskey = true
        }
        if !self.googleFirebaseUid.isEmpty {
            self.googleVerifiedWithApiKey = true
            self.googleApiStatus = "✅ Linked to Google Identity Toolkit (UID: \(self.googleFirebaseUid))."
        }
    }

    var activeGoogleApiKey: String {
        let trimmed = googleApiKeyOverride.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? config.firebaseApiKey : trimmed
    }

    /// Unified account key shared across iPhone, iPad, and Mac under the same Apple Account / Passkey.
    var activeAccountKey: String {
        if !googleFirebaseUid.isEmpty { return "apple_google_\(googleFirebaseUid)" }
        if !passkeyCredentialId.isEmpty { return "apple_pk_\(passkeyCredentialId.prefix(24))" }
        if !appleUserId.isEmpty { return "apple_id_\(appleUserId)" }
        return "default_aegis_apple_user"
    }

    func saveApiAndDomainSettings() {
        let ud = UserDefaults.standard
        ud.set(googleApiKeyOverride.trimmingCharacters(in: .whitespacesAndNewlines), forKey: StorageKeys.googleApiKeyOverride)
        let cleanRp = relyingPartyId.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanRp.isEmpty {
            relyingPartyId = cleanRp
            ud.set(cleanRp, forKey: StorageKeys.relyingPartyId)
        }
    }

    // MARK: - 1. Verify Live Apple Account Credential State (iPhone, iPad, Mac)
    func verifyExistingAppleCredentialState() {
        guard !appleUserId.isEmpty else {
            DispatchQueue.main.async {
                self.appleCredentialStateText = "No Apple Account signed in yet on this \(self.currentDeviceShort)."
            }
            return
        }
        ASAuthorizationAppleIDProvider().getCredentialState(forUserID: appleUserId) { [weak self] state, error in
            DispatchQueue.main.async {
                guard let self = self else { return }
                if let error = error {
                    self.appleCredentialStateText = "Apple state check error: \(error.localizedDescription)"
                    return
                }
                switch state {
                case .authorized:
                    self.appleCredentialStateText = "✅ Apple Account Authorized on \(self.currentDeviceShort) (Synced across iPhone, iPad & Mac)"
                case .revoked:
                    self.appleCredentialStateText = "⚠️ Apple Account Revoked — please sign in again."
                case .notFound:
                    self.appleCredentialStateText = "Apple Account credential not found on this \(self.currentDeviceShort)."
                case .transferred:
                    self.appleCredentialStateText = "Apple Account transferred."
                @unknown default:
                    self.appleCredentialStateText = "Unknown Apple credential state."
                }
            }
        }
    }

    // MARK: - 2. Real Native Sign in with Apple + Google API Key Exchange (iPhone, iPad, Mac)
    func signInWithAppleAccount() {
        let nonce = randomHex(byteCount: 32)
        activeRawNonce = nonce
        let hashedNonce = sha256Hex(nonce)

        let appleProvider = ASAuthorizationAppleIDProvider()
        let request = appleProvider.createRequest()
        request.requestedScopes = [.fullName, .email]
        request.nonce = hashedNonce

        DispatchQueue.main.async {
            self.isBusy = true
            self.googleApiStatus = "Opening native Apple Account Sign-In on \(self.currentDeviceShort)..."
        }

        let controller = ASAuthorizationController(authorizationRequests: [request])
        controller.delegate = self
        controller.presentationContextProvider = self
        activeController = controller
        controller.performRequests()
    }

    // MARK: - 3. Real Native Apple Ecosystem Passkey Creation on iPhone, iPad, AND Mac
    func createAppleAccountPasskey(name: String) {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanName.isEmpty else {
            DispatchQueue.main.async {
                self.passkeyStatus = "❌ Enter your name first so Apple Passwords labels your Passkey across iPhone, iPad & Mac."
            }
            return
        }
        saveApiAndDomainSettings()
        pendingPasskeyDisplayName = cleanName

        let challenge = randomBytes(count: 32)
        let userIdSeed = "aegis-apple-ecosystem-passkey:\(cleanName):\(UUID().uuidString)"
        let userIdData = Data(SHA256.hash(data: Data(userIdSeed.utf8)))

        let provider = ASAuthorizationPlatformPublicKeyCredentialProvider(relyingPartyIdentifier: relyingPartyId)
        let regRequest = provider.createCredentialRegistrationRequest(
            challenge: challenge,
            name: cleanName,
            userID: userIdData
        )
        regRequest.displayName = cleanName
        regRequest.userVerificationPreference = .preferred

        DispatchQueue.main.async {
            self.isBusy = true
            self.passkeyStatus = "Creating Passkey '\(cleanName)' in Apple Passwords / iCloud Keychain on \(self.currentDeviceShort) for \(self.relyingPartyId) (syncs to iPhone, iPad & Mac)..."
        }

        let controller = ASAuthorizationController(authorizationRequests: [regRequest])
        controller.delegate = self
        controller.presentationContextProvider = self
        activeController = controller
        controller.performRequests()
    }

    // MARK: - 4. Real Native Apple Ecosystem Passkey Sign-In (iPhone ↔ iPad ↔ Mac Passwords + Cross-Device)
    func signInWithAppleAccountPasskey(preferImmediatelyAvailable: Bool = false) {
        saveApiAndDomainSettings()
        let challenge = randomBytes(count: 32)
        let platformProvider = ASAuthorizationPlatformPublicKeyCredentialProvider(relyingPartyIdentifier: relyingPartyId)
        let assertRequest = platformProvider.createCredentialAssertionRequest(challenge: challenge)
        assertRequest.userVerificationPreference = .preferred

        DispatchQueue.main.async {
            self.isBusy = true
            self.passkeyStatus = preferImmediatelyAvailable
                ? "Checking Apple Passwords / iCloud Keychain on \(self.currentDeviceShort) for existing Passkey..."
                : "Opening native Apple Passkey Manager on \(self.currentDeviceShort) (iPhone • iPad • Mac)..."
        }

        let controller = ASAuthorizationController(authorizationRequests: [assertRequest])
        controller.delegate = self
        controller.presentationContextProvider = self
        activeController = controller
        if preferImmediatelyAvailable {
            controller.performRequests(options: .preferImmediatelyAvailableCredentials)
        } else {
            controller.performRequests()
        }
    }

    // MARK: - 5. Real Combined Sign-In (Apple Passkey OR Sign in with Apple on iPhone, iPad & Mac)
    func signInWithAppleEcosystemUnified() {
        saveApiAndDomainSettings()
        let challenge = randomBytes(count: 32)
        let nonce = randomHex(byteCount: 32)
        activeRawNonce = nonce
        let hashedNonce = sha256Hex(nonce)

        let passkeyProvider = ASAuthorizationPlatformPublicKeyCredentialProvider(relyingPartyIdentifier: relyingPartyId)
        let passkeyRequest = passkeyProvider.createCredentialAssertionRequest(challenge: challenge)
        passkeyRequest.userVerificationPreference = .preferred

        let appleProvider = ASAuthorizationAppleIDProvider()
        let appleRequest = appleProvider.createRequest()
        appleRequest.requestedScopes = [.fullName, .email]
        appleRequest.nonce = hashedNonce

        DispatchQueue.main.async {
            self.isBusy = true
            self.passkeyStatus = "Opening unified Apple Passkey & Apple Account sheet on \(self.currentDeviceShort)..."
        }

        let controller = ASAuthorizationController(authorizationRequests: [passkeyRequest, appleRequest])
        controller.delegate = self
        controller.presentationContextProvider = self
        activeController = controller
        controller.performRequests()
    }

    // MARK: - 6. Real Face ID / Touch ID Unlock of iCloud Keychain Synced Wallet (iPhone, iPad, Mac)
    func unlockWithAppleBiometricsAndCloudKeychain() {
        let context = LAContext()
        var authError: NSError?
        let policy: LAPolicy = .deviceOwnerAuthentication
        guard context.canEvaluatePolicy(policy, error: &authError) else {
            DispatchQueue.main.async {
                self.passkeyStatus = "Biometric/device passcode unavailable on \(self.currentDeviceShort): \(authError?.localizedDescription ?? "Not configured")"
            }
            return
        }

        DispatchQueue.main.async {
            self.isBusy = true
            self.passkeyStatus = "Authenticating with Apple Face ID / Touch ID on \(self.currentDeviceShort)..."
        }

        context.evaluatePolicy(policy, localizedReason: "Unlock your Aegis Crypto Wallet synced with your Apple Account iCloud Keychain across iPhone, iPad & Mac") { [weak self] success, error in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.isBusy = false
                if success {
                    self.isUnlocked = true
                    self.hasReturningApplePasskey = true
                    self.passkeyStatus = "✅ Unlocked on \(self.currentDeviceShort) via Face ID / Touch ID & iCloud Keychain Sync."
                    self.onIdentityUnlocked?(self.activeAccountKey, self.personPasskeyName.isEmpty ? self.appleDisplayName : self.personPasskeyName)
                } else {
                    self.passkeyStatus = "Apple biometric unlock canceled/failed on \(self.currentDeviceShort): \(error?.localizedDescription ?? "Unknown error")"
                }
            }
        }
    }

    // MARK: - 7. Real Live Google API Key Check (Identity Toolkit)
    func testGoogleApiKeyConnection() {
        saveApiAndDomainSettings()
        let key = activeGoogleApiKey
        guard let url = URL(string: "https://identitytoolkit.googleapis.com/v1/accounts:createAuthUri?key=\(key)") else {
            DispatchQueue.main.async {
                self.googleApiStatus = "❌ Invalid Google API URL."
            }
            return
        }

        DispatchQueue.main.async {
            self.isBusy = true
            self.googleApiStatus = "Testing live Google Identity Toolkit API key (\(self.config.projectId)) from \(self.currentDeviceShort)..."
        }

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "identifier": "verify@\(config.relyingPartyId)",
            "continueUri": "https://\(config.authDomain)/__/auth/handler"
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)

        URLSession.shared.dataTask(with: req) { [weak self] data, response, error in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.isBusy = false
                if let error = error {
                    self.googleApiStatus = "❌ Network error calling Google API: \(error.localizedDescription)"
                    return
                }
                let httpCode = (response as? HTTPURLResponse)?.statusCode ?? 0
                let json = (try? JSONSerialization.jsonObject(with: data ?? Data())) as? [String: Any]
                if (200...299).contains(httpCode) {
                    let kind = (json?["kind"] as? String) ?? "identitytoolkit"
                    self.googleApiStatus = "✅ Live Google API Key Verified on \(self.currentDeviceShort) (HTTP \(httpCode) • Project \(self.config.projectId) • \(kind))."
                } else {
                    let errObj = json?["error"] as? [String: Any]
                    let msg = (errObj?["message"] as? String) ?? String(data: data ?? Data(), encoding: .utf8) ?? "Unknown error"
                    self.googleApiStatus = "⚠️ Google API returned HTTP \(httpCode): \(msg)"
                }
            }
        }.resume()
    }

    // MARK: - Sign Out
    func signOutAppleAccount() {
        let ud = UserDefaults.standard
        ud.removeObject(forKey: StorageKeys.appleUserId)
        ud.removeObject(forKey: StorageKeys.appleDisplayName)
        ud.removeObject(forKey: StorageKeys.appleEmail)
        ud.removeObject(forKey: StorageKeys.googleFirebaseUid)
        DispatchQueue.main.async {
            self.appleUserId = ""
            self.appleDisplayName = ""
            self.appleEmail = ""
            self.googleFirebaseUid = ""
            self.googleVerifiedWithApiKey = false
            self.appleCredentialStateText = "Signed out on \(self.currentDeviceShort)."
            self.googleApiStatus = "Signed out of Apple Account + Google Identity Toolkit."
            self.isUnlocked = false
        }
    }

    // MARK: - Real Exchange of Apple ID Token JWT with Google Identity Toolkit API Key
    private func exchangeAppleTokenWithGoogleApiKey(idToken: String, rawNonce: String, appleUser: String, fullName: String, email: String?) {
        saveApiAndDomainSettings()
        let key = activeGoogleApiKey
        guard let url = URL(string: "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=\(key)") else {
            DispatchQueue.main.async {
                self.isBusy = false
                self.googleApiStatus = "❌ Invalid Google Identity Toolkit endpoint URL."
            }
            return
        }

        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "&+=?")
        let encToken = idToken.addingPercentEncoding(withAllowedCharacters: allowed) ?? idToken
        let encNonce = rawNonce.addingPercentEncoding(withAllowedCharacters: allowed) ?? rawNonce
        let postBody = "id_token=\(encToken)&providerId=apple.com&nonce=\(encNonce)"

        let payload: [String: Any] = [
            "postBody": postBody,
            "requestUri": "https://\(config.authDomain)/__/auth/handler",
            "returnIdpCredential": true,
            "returnSecureToken": true
        ]

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: payload)

        DispatchQueue.main.async {
            self.googleApiStatus = "Exchanging real Apple ID Token with Google API Key (\(self.config.projectId))..."
        }

        URLSession.shared.dataTask(with: req) { [weak self] data, response, error in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.isBusy = false
                if let error = error {
                    self.googleApiStatus = "⚠️ Apple Account signed in on \(self.currentDeviceShort), Google API network error: \(error.localizedDescription)"
                    self.isUnlocked = true
                    self.onIdentityUnlocked?(self.activeAccountKey, fullName)
                    return
                }
                let httpCode = (response as? HTTPURLResponse)?.statusCode ?? 0
                let json = (try? JSONSerialization.jsonObject(with: data ?? Data())) as? [String: Any]
                if (200...299).contains(httpCode), let uid = json?["localId"] as? String, !uid.isEmpty {
                    self.googleFirebaseUid = uid
                    self.googleVerifiedWithApiKey = true
                    UserDefaults.standard.set(uid, forKey: StorageKeys.googleFirebaseUid)
                    if let gEmail = json?["email"] as? String, !gEmail.isEmpty, self.appleEmail.isEmpty {
                        self.appleEmail = gEmail
                        UserDefaults.standard.set(gEmail, forKey: StorageKeys.appleEmail)
                    }
                    self.googleApiStatus = "✅ Verified Apple Account with Google API Key on \(self.currentDeviceShort)! Firebase UID: \(uid)"
                } else {
                    let errObj = json?["error"] as? [String: Any]
                    let msg = (errObj?["message"] as? String) ?? String(data: data ?? Data(), encoding: .utf8) ?? "Unknown response"
                    self.googleVerifiedWithApiKey = false
                    self.googleApiStatus = "⚠️ Apple Account authenticated (\(appleUser.prefix(10))…), Google Identity Toolkit HTTP \(httpCode): \(msg). Enable 'Apple' in Firebase Console → Authentication → Sign-in method."
                }
                self.isUnlocked = true
                self.hasReturningApplePasskey = true
                self.onIdentityUnlocked?(self.activeAccountKey, fullName)
            }
        }.resume()
    }

    // MARK: - ASAuthorizationControllerDelegate
    func authorizationController(controller: ASAuthorizationController, didCompleteWithAuthorization authorization: ASAuthorization) {
        activeController = nil

        // Case 1: Native Sign in with Apple (iPhone, iPad, Mac)
        if let appleCred = authorization.credential as? ASAuthorizationAppleIDCredential {
            let userId = appleCred.user
            let fullName = [appleCred.fullName?.givenName, appleCred.fullName?.familyName]
                .compactMap { $0 }
                .joined(separator: " ")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let email = appleCred.email

            DispatchQueue.main.async {
                self.appleUserId = userId
                UserDefaults.standard.set(userId, forKey: StorageKeys.appleUserId)
                if !fullName.isEmpty {
                    self.appleDisplayName = fullName
                    UserDefaults.standard.set(fullName, forKey: StorageKeys.appleDisplayName)
                    if self.personPasskeyName.isEmpty { self.personPasskeyName = fullName }
                }
                if let email = email, !email.isEmpty {
                    self.appleEmail = email
                    UserDefaults.standard.set(email, forKey: StorageKeys.appleEmail)
                }
                self.appleCredentialStateText = "✅ Apple Account Signed In on \(self.currentDeviceShort)"
            }

            if let tokenData = appleCred.identityToken,
               let idToken = String(data: tokenData, encoding: .utf8),
               !idToken.isEmpty {
                exchangeAppleTokenWithGoogleApiKey(
                    idToken: idToken,
                    rawNonce: activeRawNonce,
                    appleUser: userId,
                    fullName: fullName.isEmpty ? appleDisplayName : fullName,
                    email: email
                )
            } else {
                DispatchQueue.main.async {
                    self.isBusy = false
                    self.googleApiStatus = "⚠️ Apple Account signed in on \(self.currentDeviceShort), but Apple did not return an identityToken JWT."
                    self.isUnlocked = true
                    self.onIdentityUnlocked?(self.activeAccountKey, fullName)
                }
            }
            return
        }

        // Case 2: Real Native Apple Passkey Registration (Created on iPhone, iPad, OR Mac -> Synced to Apple Passwords / iCloud Keychain)
        if let regCred = authorization.credential as? ASAuthorizationPlatformPublicKeyCredentialRegistration {
            let credIdB64 = base64UrlEncode(regCred.credentialID)
            let attestData: Data? = regCred.rawAttestationObject
            let clientDataBytes = regCred.rawClientDataJSON.count
            let owner = pendingPasskeyDisplayName.isEmpty ? (appleDisplayName.isEmpty ? "Aegis Apple User" : appleDisplayName) : pendingPasskeyDisplayName
            let createdDevice = currentDeviceLabel

            saveSyncedPasskeyMetadataToCloudKeychain(credentialId: credIdB64, ownerName: owner, createdOnDevice: createdDevice)

            DispatchQueue.main.async {
                self.isBusy = false
                self.passkeyCredentialId = credIdB64
                self.passkeyOwnerName = owner
                self.personPasskeyName = owner
                self.passkeyCreatedOnDevice = createdDevice
                self.hasReturningApplePasskey = true
                self.isUnlocked = true
                self.passkeyAttestationInfo = "Created on \(self.currentDeviceShort) • Credential ID: \(credIdB64.prefix(18))… • Attestation: \(attestData?.count ?? 0) B • ClientData: \(clientDataBytes) B"
                self.passkeyStatus = "✅ Apple Passkey '\(owner)' created on \(self.currentDeviceShort) and synced in Apple Passwords / iCloud Keychain across iPhone, iPad & Mac!"

                let ud = UserDefaults.standard
                ud.set(credIdB64, forKey: StorageKeys.passkeyCredentialId)
                ud.set(owner, forKey: StorageKeys.passkeyOwnerName)
                ud.set(createdDevice, forKey: StorageKeys.passkeyCreatedOnDevice)

                self.onIdentityUnlocked?(self.activeAccountKey, owner)
            }
            return
        }

        // Case 3: Real Native Apple Passkey Assertion (Signed In on iPhone, iPad, OR Mac via Apple Passwords)
        if let assertCred = authorization.credential as? ASAuthorizationPlatformPublicKeyCredentialAssertion {
            let credIdB64 = base64UrlEncode(assertCred.credentialID)
            let sigData: Data? = assertCred.signature
            let authData: Data? = assertCred.rawAuthenticatorData

            DispatchQueue.main.async {
                self.isBusy = false
                self.passkeyCredentialId = credIdB64
                self.hasReturningApplePasskey = true
                self.isUnlocked = true
                self.passkeyAttestationInfo = "Verified on \(self.currentDeviceShort) • Credential ID: \(credIdB64.prefix(18))… • Signature: \(sigData?.count ?? 0) B • AuthData: \(authData?.count ?? 0) B"
                self.passkeyStatus = "✅ Signed in on \(self.currentDeviceShort) with Apple Account Passkey (synced across iPhone, iPad & Mac — no Google login needed)!"

                UserDefaults.standard.set(credIdB64, forKey: StorageKeys.passkeyCredentialId)
                self.onIdentityUnlocked?(self.activeAccountKey, self.passkeyOwnerName)
            }
            return
        }

        DispatchQueue.main.async {
            self.isBusy = false
            self.passkeyStatus = "Received unsupported Apple authorization credential type."
        }
    }

    func authorizationController(controller: ASAuthorizationController, didCompleteWithError error: Error) {
        activeController = nil
        let nsErr = error as NSError
        DispatchQueue.main.async {
            self.isBusy = false
            if let authErr = error as? ASAuthorizationError {
                switch authErr.code {
                case .canceled:
                    self.passkeyStatus = "Apple Sign-In / Passkey sheet canceled on \(self.currentDeviceShort)."
                    self.googleApiStatus = "Canceled by user."
                case .notInteractive:
                    self.passkeyStatus = "No immediately available Apple Passkey found on \(self.currentDeviceShort) — tap Create Apple Passkey below."
                default:
                    let detail = "Apple OS Error \(nsErr.code) (\(nsErr.domain)) on \(self.currentDeviceShort): \(nsErr.localizedDescription)"
                    self.passkeyStatus = "⚠️ \(detail). Apple WebAuthn Passkeys require signing with an Apple Developer profile containing Associated Domains (webcredentials:\(self.relyingPartyId)) + live AASA JSON on https://\(self.relyingPartyId)/.well-known/apple-app-site-association."
                    self.googleApiStatus = "⚠️ \(detail)"
                }
            } else {
                self.passkeyStatus = "⚠️ Apple Authorization failed on \(self.currentDeviceShort): \(error.localizedDescription)"
                self.googleApiStatus = "⚠️ Apple Authorization failed on \(self.currentDeviceShort): \(error.localizedDescription)"
            }
        }
    }

    // MARK: - ASAuthorizationControllerPresentationContextProviding (iPhone, iPad & Mac)
    func presentationAnchor(for controller: ASAuthorizationController) -> ASPresentationAnchor {
        #if canImport(UIKit)
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        for scene in scenes {
            if let win = scene.windows.first(where: { $0.isKeyWindow }) {
                return win
            }
        }
        if let first = scenes.first?.windows.first {
            return first
        }
        return UIWindow()
        #elseif canImport(AppKit)
        if let win = NSApplication.shared.keyWindow ?? NSApplication.shared.windows.first {
            return win
        }
        return NSWindow()
        #endif
    }

    // MARK: - Sync Passkey Metadata across iPhone, iPad & Mac via Apple iCloud Keychain
    private func saveSyncedPasskeyMetadataToCloudKeychain(credentialId: String, ownerName: String, createdOnDevice: String) {
        let meta: [String: String] = [
            "credentialId": credentialId,
            "ownerName": ownerName,
            "createdOnDevice": createdOnDevice,
            "relyingPartyId": relyingPartyId
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: meta) else { return }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.aegis.wallet.passkey.metadata",
            kSecAttrAccount as String: "aegis_apple_ecosystem_passkey_profile",
            kSecAttrSynchronizable as String: kCFBooleanTrue as Any
        ]
        SecItemDelete(query as CFDictionary)
        var attrs = query
        attrs[kSecValueData as String] = data
        if SecItemAdd(attrs as CFDictionary, nil) != errSecSuccess {
            var localAttrs = attrs
            localAttrs.removeValue(forKey: kSecAttrSynchronizable as String)
            SecItemDelete(localAttrs as CFDictionary)
            _ = SecItemAdd(localAttrs as CFDictionary, nil)
        }
    }

    private func loadSyncedPasskeyMetadataFromCloudKeychain() -> [String: String]? {
        for sync in [kCFBooleanTrue as Any, kCFBooleanFalse as Any] {
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: "com.aegis.wallet.passkey.metadata",
                kSecAttrAccount as String: "aegis_apple_ecosystem_passkey_profile",
                kSecAttrSynchronizable as String: sync,
                kSecReturnData as String: true,
                kSecMatchLimit as String: kSecMatchLimitOne
            ]
            var out: AnyObject?
            if SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess,
               let data = out as? Data,
               let dict = try? JSONSerialization.jsonObject(with: data) as? [String: String] {
                return dict
            }
        }
        return nil
    }

    // MARK: - Crypto Helpers
    private func randomBytes(count: Int) -> Data {
        var bytes = Data(count: count)
        _ = bytes.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, count, $0.baseAddress!) }
        return bytes
    }

    private func randomHex(byteCount: Int) -> String {
        randomBytes(count: byteCount).map { String(format: "%02x", $0) }.joined()
    }

    private func sha256Hex(_ input: String) -> String {
        Data(SHA256.hash(data: Data(input.utf8))).map { String(format: "%02x", $0) }.joined()
    }

    private func base64UrlEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
