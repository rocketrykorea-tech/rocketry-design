// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

/**
 * Local builds can run the self-test, which replaces the open design and which any app can start.
 * Build-Release.ps1 compiles this constant as false, so the store build does not contain the test.
 */
final class BuildMode {
    static final boolean SELF_TEST = true;

    private BuildMode() {}
}
