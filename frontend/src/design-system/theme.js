import { colors } from "./colors.js";

export function getThemeTokens(isDark = false) {
  return isDark ? colors.dark : colors.light;
}

export default getThemeTokens;
