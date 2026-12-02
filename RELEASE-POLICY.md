# HLS App Releases

Official distribution repository for Holistic Learning System. This repository must contain no school data, private application source, signing keys, passwords, or Central Admin APKs.

## Release process
1. Verify the APK's actual package, signing certificate, version code and SHA-256 against the original installed production app and trusted build records. Do not re-sign an existing app.
2. Create a **draft** GitHub release with a unique tag, e.g. parent-v2.0.8. Attach the original APK as a release asset, not as a repository commit. Do not include sensitive or private files.
3. Run the APK audit workflow with the draft tag, exact APK asset filename, expected package ID, trusted signer SHA-256, and previous production version code. The signing fingerprint must come from a trusted earlier APK, not from the unverified candidate itself.
4. Independently test fresh installation, upgrade, data retention, permissions and synchronisation on actual supported devices. A successful static audit is not a device test.
5. Approve the release and publish the GitHub draft. Record the immutable release asset URL and verification evidence in the private HLS release registry; publish the corresponding registry record. Never publish solely because a file exists in this repository.
6. Check the HLS App Centre download and existing permanent QR route. Withdraw the registry release if any defect is discovered. A public GitHub release URL may remain reachable independently of the App Centre; manage the release asset itself if removal is required.

Public App Centre: https://holistic-app-centre.vercel.app/

No public release of the Central Admin application. No paid services or automatic publication.
