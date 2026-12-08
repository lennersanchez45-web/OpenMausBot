export interface PlatformInfo {
  platform: string;
  arch: string;
  isAndroid: boolean;
  isTermux: boolean;
  isArm64: boolean;
  profile: string | null;
  termuxProfile: boolean;
}

export function detectPlatform(
  env: Record<string, string | undefined> = process.env,
  platform: string = process.platform,
  arch: string = process.arch,
): PlatformInfo {
  const prefix = env.PREFIX ?? "";
  const isTermux =
    Boolean(env.TERMUX_VERSION) ||
    prefix.includes("com.termux") ||
    (env.HOME ?? "").includes("com.termux");
  const isAndroid = platform === "android" || isTermux;
  const profile = env.OMB_PROFILE?.trim().toLowerCase() || null;
  return {
    platform,
    arch,
    isAndroid,
    isTermux,
    isArm64: arch === "arm64" || arch === "aarch64",
    profile,
    termuxProfile: profile === "termux" || (isTermux && profile === null),
  };
}

export function termuxDisabledFeatures(
  env: Record<string, string | undefined> = process.env,
  platform: string = process.platform,
  arch: string = process.arch,
): string[] {
  if (!detectPlatform(env, platform, arch).termuxProfile) return [];
  const flags: Array<[string, string]> = [
    ["OMB_DISABLE_ELECTRON", "electron"],
    ["OMB_DISABLE_BROWSER", "browser"],
    ["OMB_DISABLE_CUA", "cua"],
    ["OMB_DISABLE_DUCKDB", "duckdb"],
    ["OMB_DISABLE_ENTERPRISE", "enterprise"],
  ];
  return flags.filter(([name]) => env[name] === "1").map(([, feature]) => feature);
}
