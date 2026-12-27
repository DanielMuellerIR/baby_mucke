#!/usr/bin/env swift
// Eigenständige Android-Identität im macOS-Anmeldeschlüsselbund. Nur die
// passwortgeschützte PKCS#12-Datei wird für apksigner kurz materialisiert.
// Weder Gradle noch dessen Plugins brauchen Zugriff auf den Schlüssel.
import Foundation
import Security

struct Identity: Codable {
    let store: Data
    let password: Data
}

enum SigningError: Error {
    case usage, outputExists, missingTool(String), toolFailed(String, Int32), keychain(OSStatus), invalidIdentity
}

let account = "de.babymucke.radio"
let query: [String: Any] = [
    kSecClass as String: kSecClassGenericPassword,
    kSecAttrAccount as String: account,
    kSecAttrService as String: "Baby, Mucke! Android Signing"
]

func run(_ tool: URL, _ arguments: [String], input: Data = Data()) throws {
    let process = Process()
    process.executableURL = tool
    process.arguments = arguments
    let pipe = Pipe()
    process.standardInput = pipe
    try process.run()
    try pipe.fileHandleForWriting.write(contentsOf: input)
    try pipe.fileHandleForWriting.close()
    process.waitUntilExit()
    guard process.terminationStatus == 0 else {
        throw SigningError.toolFailed(tool.lastPathComponent, process.terminationStatus)
    }
}

func readIdentity() throws -> Identity {
    var request = query
    request[kSecReturnData as String] = true
    var item: CFTypeRef?
    let status = SecItemCopyMatching(request as CFDictionary, &item)
    guard status == errSecSuccess else { throw SigningError.keychain(status) }
    guard let data = item as? Data else { throw SigningError.invalidIdentity }
    return try PropertyListDecoder().decode(Identity.self, from: data)
}

func createIdentity(at path: URL, keytool: URL) throws {
    // SecItemAdd lehnt Duplikate ab. Ein vorhandener Schlüssel wird nie ersetzt.
    var bytes = [UInt8](repeating: 0, count: 32)
    let status = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
    guard status == errSecSuccess else { throw SigningError.keychain(status) }
    let password = Data(bytes).base64EncodedData() + Data([10])
    try run(keytool, [
        "-genkeypair", "-alias", account, "-keyalg", "EC", "-groupname", "secp256r1",
        "-validity", "15000", "-dname", "CN=Baby Mucke Android",
        "-storetype", "PKCS12", "-keystore", path.path, "-storepass:file", "/dev/stdin"
    ], input: password)
    let identity = Identity(store: try Data(contentsOf: path), password: password)
    var attributes = query
    attributes[kSecValueData as String] = try PropertyListEncoder().encode(identity)
    let result = SecItemAdd(attributes as CFDictionary, nil)
    guard result == errSecSuccess else { throw SigningError.keychain(result) }
}

func sign() throws {
    let env = ProcessInfo.processInfo.environment
    let files = FileManager.default
    let args = Array(CommandLine.arguments.dropFirst())
    let create = args.first == "--create-key"
    guard args.count == (create ? 3 : 2), let sdk = env["ANDROID_HOME"], let java = env["JAVA_HOME"] else {
        throw SigningError.usage
    }
    let input = URL(fileURLWithPath: args[args.count - 2])
    let output = URL(fileURLWithPath: args[args.count - 1])
    guard !files.fileExists(atPath: output.path) else { throw SigningError.outputExists }
    let signer = URL(fileURLWithPath: sdk).appendingPathComponent("build-tools/35.0.0/apksigner")
    let keytool = URL(fileURLWithPath: java).appendingPathComponent("bin/keytool")
    for tool in [signer, keytool] where !files.isExecutableFile(atPath: tool.path) {
        throw SigningError.missingTool(tool.lastPathComponent)
    }
    guard files.isReadableFile(atPath: input.path) else { throw SigningError.usage }
    let dir = files.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    try files.createDirectory(at: dir, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
    defer { try? files.removeItem(at: dir) }
    let store = dir.appendingPathComponent("identity.p12")
    if create { try createIdentity(at: store, keytool: keytool) }
    let identity = try readIdentity()
    try identity.store.write(to: store, options: .atomic)
    let result = dir.appendingPathComponent("signed.apk")
    try run(signer, [
        "sign", "--ks", store.path, "--ks-key-alias", account, "--ks-pass", "stdin",
        "--v4-signing-enabled", "false", "--out", result.path, input.path
    ], input: identity.password)
    try run(signer, ["verify", "--verbose", "--print-certs", result.path])
    try files.copyItem(at: result, to: output)
    print(output.path)
}

do {
    try sign()
} catch {
    // Keine Fehlerobjekte mit möglicherweise sensiblen Nutzdaten ausgeben.
    switch error {
    case SigningError.keychain(let status):
        fputs("Schlüsselbund-Fehler \(status). Für Updates die vorhandene Identität verwenden.\n", stderr)
    case SigningError.outputExists:
        fputs("Ausgabedatei existiert bereits.\n", stderr)
    case SigningError.missingTool(let name):
        fputs("Werkzeug fehlt: \(name)\n", stderr)
    case SigningError.usage:
        fputs("JAVA_HOME und ANDROID_HOME setzen. Aufruf: sign-android.swift [--create-key] UNSIGNED.apk OUT.apk\n", stderr)
    default:
        fputs("Android-Signierung fehlgeschlagen.\n", stderr)
    }
    exit(1)
}
