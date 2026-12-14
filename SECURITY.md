# Security policy

## Supported versions

Fixes go into the latest release on [GitLab Releases](https://gitlab.com/aa22396584/wear-pointer/-/releases) and the Google Play build that matches it. Older versions are not patched.

## Reporting a vulnerability

Please do not open a public issue for a security problem. Open a **confidential issue** on GitLab instead: go to https://gitlab.com/aa22396584/wear-pointer/-/issues/new and tick "This issue is confidential" before you submit. If you have no GitLab account, use the contact address in the [privacy policy](public/privacy.html).

Include the version (watch or phone app, desktop receiver), the operating systems on both ends, the link in use (`BT HID`, `BLE APP` or `ALT`), and the steps to reproduce.

This is a project maintained in spare time; there is no guaranteed response time and no bug bounty.

## What the design does and does not protect

Known properties, so that they are not reported as new findings:

- **`BLE APP` has no pairing and no authentication.** The GATT characteristics do not require an encrypted link, and the desktop receiver connects to a peripheral that advertises the service UUID. Someone in Bluetooth range who advertises that UUID while the receiver is scanning could move the pointer, click and scroll; a central that connects to the watch or phone while it advertises can subscribe to the motion stream. `wear-pointer --device MATCH` narrows which peripheral the receiver accepts, but a name or an address can be copied, so it is a filter, not authentication. Quit the receiver when you are not using it. See the last section of [protocol/SPEC.md](protocol/SPEC.md).
- **`BT HID` relies on the host's Bluetooth pairing.** The watch or phone is a standard Bluetooth mouse; link security is whatever the host's Bluetooth stack negotiates.
- **Neither link has a keyboard channel.** Both carry pointer motion, button and scroll events; `BLE APP` also carries mode, DPI and watch statistics.
- **The Android apps do not request the `INTERNET` permission.**
- **The desktop receiver injects input.** It needs the Accessibility permission on macOS, and write access to `/dev/uinput` if you build and use the optional `uinput` backend on Linux. Grant these only to builds you trust; release archives come with `SHA256SUMS.txt`.

Reports that are in scope include: a way to make the receiver or the apps do more than move, click and scroll the pointer; memory-safety or parsing bugs in the packet decoder; a way for another app on the watch, phone or computer to gain something through wear-pointer; and problems in the release or install scripts.
