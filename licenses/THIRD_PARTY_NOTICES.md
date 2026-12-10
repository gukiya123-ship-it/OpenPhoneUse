# Third-party notices

OpenPhoneUse is MIT licensed. It also carries code from other projects, listed here with their notices.

## Mika — adb client for wireless debugging

`app/src/main/java/com/phoneuse/virtual/adb/` (the adb transport, TLS pairing, SPAKE2 exchange, key handling, local
port scan and connect-port selection) is ported from **Mika** (<https://github.com/wangzan101/Mika>), files under
`core/src/main/kotlin/com/wangzan101/mika/core/device/adb/` and
`app/src/main/java/com/wangzan101/mika/cap/phone/shell/adb/`, which are licensed under the Apache License, Version 2.0.

```
Copyright 2026 wangzan101

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

Changes made for OpenPhoneUse: the package was renamed, comments and the shell-user plumbing were rewritten, the old
`adb tcpip` RSA authorization path was dropped (the wireless debugging port speaks TLS), the script transport over
`exec:` and the connection lifecycle were added, and the certificate's common name is `PhoneUse`.
