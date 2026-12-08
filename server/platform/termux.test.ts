import { describe, expect, it } from "vitest";

import { detectPlatform, termuxDisabledFeatures } from "./termux.ts";

describe("detectPlatform", () => {
  it("detects Termux on Android ARM64", () => {
    const info = detectPlatform(
      { TERMUX_VERSION: "0.118", PREFIX: "/data/data/com.termux/files/usr" },
      "android",
      "arm64",
    );
    expect(info).toMatchObject({
      isAndroid: true,
      isTermux: true,
      isArm64: true,
      termuxProfile: true,
    });
  });

  it("does not claim Termux on desktop Linux", () => {
    const info = detectPlatform({}, "linux", "x64");
    expect(info.isAndroid).toBe(false);
    expect(info.isTermux).toBe(false);
    expect(info.termuxProfile).toBe(false);
  });

  it("honours an explicit termux profile and disable flags", () => {
    const env = {
      OMB_PROFILE: "termux",
      OMB_DISABLE_ELECTRON: "1",
      OMB_DISABLE_DUCKDB: "1",
      OMB_DISABLE_ENTERPRISE: "1",
    };
    expect(detectPlatform(env, "linux", "arm64").termuxProfile).toBe(true);
    expect(termuxDisabledFeatures(env, "linux", "arm64")).toEqual([
      "electron",
      "duckdb",
      "enterprise",
    ]);
  });
});
