# Security policy

Please report possible privacy or security issues privately through the repository’s private vulnerability reporting feature if it is enabled. Use a synthetic example and include the app version, Android version, and reproduction steps. Avoid sending personal usage records, full device logs, or backups. Coordinate public disclosure after a fix is available.

Waqto keeps data in private Android application storage. It uses the Internet permission only to check GitHub for updates and download them when you ask. Before installing, it checks the file’s size, its SHA-256 digest when GitHub provides one, the package name, the version, and the signing certificate. Keep exported files in storage you control. The app uses Android backup exclusions and includes a packaged-manifest check in CI.
