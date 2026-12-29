#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace moss {
// O SHA-256 do checkpoint é validado antes da chamada. Lemos apenas as regiões
// BF16 contíguas descritas pelo layout do APK, sem interpretar pickle no celular.
inline float expand(uint16_t sample) {
    const uint32_t bits = static_cast<uint32_t>(sample) << 16;
    float value;
    std::memcpy(&value, &bits, sizeof(value));
    return value;
}

inline void convert(const std::string& dir) {
    std::ifstream layout(dir + "/layout.txt");
    std::ifstream src(dir + "/pytorch_model.bin", std::ios::binary);
    std::ofstream dst(dir + "/weights.tmp", std::ios::binary);
    src.exceptions(std::ios::failbit | std::ios::badbit);
    dst.exceptions(std::ios::failbit | std::ios::badbit);
    int offset, rows, cols, quant;
    while (layout >> offset >> rows >> cols >> quant) {
        if (rows < 1 || rows > 16384 || cols < 1 || cols > 3072 || rows * cols > 16384 * 768)
            throw std::runtime_error("Layout MOSS inválido");
        src.seekg(offset);
        std::vector<uint16_t> row(cols);
        std::vector<float> values(cols), scales(rows);
        std::vector<int8_t> matrix(quant ? rows * cols : 0);
        for (int r = 0; r < rows; ++r) {
            src.read(reinterpret_cast<char*>(row.data()), cols * 2);
            std::transform(row.begin(), row.end(), values.begin(), expand);
            if (!quant) {
                dst.write(reinterpret_cast<const char*>(values.data()), cols * 4);
                continue;
            }
            float peak = 0;
            for (float v : values) peak = std::max(peak, std::abs(v));
            scales[r] = peak == 0 ? 1 : peak / 127;
            for (int c = 0; c < cols; ++c)
                matrix[c * rows + r] = static_cast<int8_t>(std::round(values[c] / scales[r]));
        }
        if (quant) {
            dst.write(reinterpret_cast<const char*>(matrix.data()), matrix.size());
            dst.write(reinterpret_cast<const char*>(scales.data()), rows * 4);
        }
    }
    dst.close();
}
} // namespace moss
