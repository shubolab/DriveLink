# Third-party components and licensing

[简体中文](THIRD_PARTY_NOTICES.md) · **English**

[shubolab](https://github.com/shubolab) publishes the DriveLink phone bridges, DLB1 protocol, USB transport, Android head unit app and bench tools under [AGPL-3.0-only](LICENSE). The software and protocols below retain their respective rights and licenses. The repository and release exclude external receiver apps, the ICCOA binary runtime, private signing keys, device identities and raw screen recordings. The two animated previews in the repository come from emulator recordings.

## MiAuto and ICCOA

DriveLink's CarWith integration follows the runtime setup in [PiggyBackBayonet/MiAuto v0.1.4](https://github.com/PiggyBackBayonet/MiAuto/tree/v0.1.4). The open-source portion of MiAuto uses [AGPL-3.0](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/LICENSE). See its [acknowledgments](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/README.zh-CN.md) and [Michael A. Reid's original copyright notice](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/COPYRIGHT_MICHAEL_REID_GPLv3AFFERO.txt).

The ICCOA CarLink runtime comes from a third party. MiAuto's [runtime documentation](https://github.com/PiggyBackBayonet/MiAuto/blob/v0.1.4/app/libs/README.md) explains the distinction between the compile-time stubs and the proprietary runtime. For CarWith, DriveLink provides the bridge source, tests and local build tools. Supply the inputs separately and check that you have permission for your intended use and any redistribution.

## DiPlay

[shihabal3amri/DiPlay 0.2.22](https://github.com/shihabal3amri/DiPlay/releases/tag/v0.2.22) receives wireless CarPlay sessions. See the [upstream repository and license](https://github.com/shihabal3amri/DiPlay/tree/v0.2.22). DriveLink CP runs as a separate Android app. It checks the receiver's package name and public signing certificate digest before opening the receiver interface. It includes neither DiPlay's receiver protocol stack nor its authentication material.

## Other dependencies

Install the Android SDK, JDK and Python as needed. Optional tools include aiohttp, pyusb, libusb-package, Node.js and FFmpeg. Trademarks and product names identify compatibility targets. DriveLink has no product certification from the manufacturers or protocol organizations.
