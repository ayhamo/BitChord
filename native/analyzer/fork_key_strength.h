// Fork: the key's confidence as the PC measures it (the extension's analysis-cases.md "The key", step 8):
// r, the Pearson correlation of the song's pitch-class profile with the winning key's table at the winning
// root, the `strength` of Essentia's KeyExtractor, 0 to 1 in practice. What audio_analysis.cpp stored before
// was the gap between its two best key scores over the best, x4 (0.001-0.035 measured on the PC's saved
// analyses), Essentia's firstToSecondRelativeStrength rather than its strength, so every 0.5 floor that reads
// it (the editor's Camelot pill, best mix, Advanced's key-aware length) hid or ignored every key.
//
// Only the confidence changes: which key wins is still audio_analysis.cpp's own choice (its template dot
// products, ties by name), and this finds that winner's table and root by its name. The formula is the one
// in the extension's scripts/key_port.mjs `key()`: r = sum (p - mean p)(T - mean T) / (sigma p * sigma T)
// with sigma = sqrt(sum (x - mean)^2), 0 when either sigma is 0. Clamped to 0..1 as the field always was.
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstddef>
#include <string>
#include <vector>

namespace bitchord::fork {

// r of [profile] (12 pitch classes, index 0 = names[0]) against [table] rotated so its tonic is [root].
inline double KeyCorrelation(const std::vector<double>& profile, const std::array<double, 12>& table, size_t root) {
  if (profile.size() != 12) return 0;
  double pm = 0;
  double tm = 0;
  for (size_t i = 0; i < 12; ++i) {
    pm += profile[i];
    tm += table[i];
  }
  pm /= 12;
  tm /= 12;
  double cov = 0;
  double pv = 0;
  double tv = 0;
  for (size_t i = 0; i < 12; ++i) {
    const double p = profile[i] - pm;
    const double t = table[(i + 12 - root) % 12] - tm;
    cov += p * t;
    pv += p * p;
    tv += t * t;
  }
  if (pv <= 0 || tv <= 0) return 0;
  return cov / (std::sqrt(pv) * std::sqrt(tv));
}

// The confidence for the key audio_analysis.cpp named [winner] ("<note> major|minor", the note from [names]),
// or 0 when the name isn't one of the 24.
inline double KeyStrength(
  const std::vector<double>& profile,
  const std::array<double, 12>& major,
  const std::array<double, 12>& minor,
  const std::array<const char*, 12>& names,
  const std::string& winner
) {
  for (size_t root = 0; root < 12; ++root) {
    const std::string note(names[root]);
    if (winner == note + " major") return std::clamp(KeyCorrelation(profile, major, root), 0.0, 1.0);
    if (winner == note + " minor") return std::clamp(KeyCorrelation(profile, minor, root), 0.0, 1.0);
  }
  return 0;
}

}  // namespace bitchord::fork
