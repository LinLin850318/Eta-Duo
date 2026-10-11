#include "safetensors_engine.h"
#include <iostream>
#include <sstream>
#include <vector>
#include <cstdlib>

// 主机端数值验证入口：加载 safetensors 模型，对给定 prompt 输出最后一个位置的 logits。
// 与 verify_safetensors.py 的 numpy 参考实现比对，证明端上直跑数学正确（不依赖设备）。
int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "usage: host_test <model.safetensors> [config.json] <tok1> [tok2 ...]\n";
        return 1;
    }
    std::string modelPath = argv[1];
    std::string cfgPath;
    int tokStart = 2;
    // 若第 2 个参数以 .json 结尾，则作为 config 显式传入
    if (argc >= 4 && std::string(argv[2]).find(".json") != std::string::npos) {
        cfgPath = argv[2];
        tokStart = 3;
    }
    duo::SafetensorsEngine eng;
    if (!eng.load(modelPath, cfgPath)) {
        std::cerr << "load failed\n";
        return 2;
    }
    std::vector<int64_t> prompt;
    for (int i = tokStart; i < argc; i++) prompt.push_back(std::strtoll(argv[i], nullptr, 10));
    std::vector<float> logits = eng.logitsAt(prompt);
    int am = 0; float best = -1e30f, sum = 0.f;
    for (size_t i = 0; i < logits.size(); i++) {
        sum += logits[i];
        if (logits[i] > best) { best = logits[i]; am = (int)i; }
    }
    std::cout << "vocab=" << logits.size() << " argmax=" << am << " sum=" << sum << "\n";
    for (size_t i = 0; i < logits.size(); i++) {
        std::cout << logits[i] << (i + 1 < logits.size() ? " " : "");
    }
    std::cout << "\n";
    return 0;
}
