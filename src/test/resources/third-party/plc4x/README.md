# Apache PLC4X test frames

The file `fixtures/regression/plc4x-frames.json` in the test resources contains 85 BACnet/IP frames from the test
suite of Apache PLC4X. The tests decode each frame and compare the result with the expected summary.

| Item | Value |
|---|---|
| Project | Apache PLC4X, https://plc4x.apache.org/ |
| Source file | `protocols/bacnetip/src/test/resources/protocols/bacnet/ParserSerializerTestsuite.xml` |
| Source commit | `8bac91beb42688002e6fc1251e58ba66b837a427` (https://github.com/apache/plc4x) |
| Copyright | The Apache Software Foundation |
| Licence | Apache License, Version 2.0: [LICENSE.txt](LICENSE.txt) |
| Upstream notice | [NOTICE.txt](NOTICE.txt), copied from the source commit |

## What was taken

For each test case of the source file: its name and its raw frame, as a hex string. The frames come from public
BACnet captures that the PLC4X test suite uses.

## Changes made by this project

- The frames were converted from the XML test suite to JSON.
- Each frame has an identifier (`PLC4X-001` and up), added by this project.
- Each frame has the result of this project's reference decoder (`bnlab_status`, `bnlab_summary`), added by this
  project.
- The PLC4X parse trees of the source file were not copied.

The changes are under the licence of this product. The frames stay under the Apache License, Version 2.0.
