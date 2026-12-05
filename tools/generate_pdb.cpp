// C++17 exact additive PDB generator. Contract: tile IDs equal goal positions.
#include <algorithm>
#include <array>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>
namespace fs = std::filesystem;
using U32 = uint32_t;
using U64 = uint64_t;
constexpr size_t CHUNK = 1u << 26;
static uint16_t adjacency[16];

static unsigned bit(unsigned p) { return 1u << p; }
static unsigned first(unsigned mask) { return __builtin_ctz(mask); }
static unsigned rank(U32 packed, int k) {
    unsigned used = 0, r = 0;
    for (int i = 0; i < k; ++i) {
        unsigned p = (packed >> (4*(k-1-i))) & 15;
        r = r * (16-i) + p - __builtin_popcount(used & (bit(p)-1));
        used |= bit(p);
    }
    return r;
}
static unsigned entries(int k) {
    unsigned n = 1;
    for (int i = 0; i < k; ++i) n *= 16-i;
    return n;
}
// All blank locations connected through untracked tiles have zero mutual cost.
static unsigned component(unsigned free, unsigned seed) {
    unsigned reached = seed, pending = seed;
    while (pending) {
        unsigned p = first(pending);
        pending &= pending-1;
        unsigned add = adjacency[p] & free & ~reached;
        reached |= add;
        pending |= add;
    }
    return reached;
}

static void generate(const std::vector<int>& group, const fs::path& dir, bool chunks) {
    const int k = static_cast<int>(group.size());
    const unsigned n = entries(k);
    std::vector<uint8_t> dist(n, 255);
    // Each bit records that the blank component containing that cell was visited.
    // BFS visits a whole zero-cost component atomically, so a bit is sufficient.
    std::vector<uint16_t> seen(n, 0);
    U32 goal = 0;
    unsigned occupied = 0;
    std::string name;
    for (int t : group) {
        goal = (goal << 4) | t;
        occupied |= bit(t);
        if (!name.empty()) name += "_";
        name += std::to_string(t);
    }
    const unsigned g = rank(goal, k);
    unsigned comp = component(0xffffu ^ occupied, bit(15));
    seen[g] = comp;
    dist[g] = 0;
    // A state is packed tile positions (32 bits) plus the reachable blank mask.
    std::vector<U64> current{(U64(comp) << 32) | goal}, next;
    size_t filled = 1;
    unsigned depth = 0;
    while (!current.empty() && filled < n) {
        if (depth >= 80) throw std::runtime_error("Distance exceeds puzzle diameter");
        next.clear();
        for (U64 state : current) {
            U32 packed = U32(state);
            unsigned blank = unsigned(state >> 32);
            unsigned positions[8], occ = 0;
            for (int i = 0; i < k; ++i) {
                positions[i] = (packed >> (4*i)) & 15;
                occ |= bit(positions[i]);
            }
            for (int i = 0; i < k; ++i) {
                unsigned from = positions[i];
                unsigned destinations = adjacency[from] & blank;
                while (destinations) {
                    unsigned to = first(destinations);
                    destinations &= destinations-1;
                    U32 moved = (packed & ~(U32(15) << (4*i))) | (U32(to) << (4*i));
                    unsigned r = rank(moved, k);
                    if (seen[r] & bit(from)) continue;
                    unsigned free = (0xffffu ^ occ) ^ bit(from) ^ bit(to);
                    unsigned c = component(free, bit(from));
                    seen[r] |= c;
                    if (dist[r] == 255) {
                        dist[r] = static_cast<uint8_t>(depth+1);
                        ++filled;
                    }
                    next.push_back((U64(c) << 32) | moved);
                }
            }
        }
        ++depth;
        std::cerr << name << " depth=" << depth << " filled=" << filled << "/" << n
                  << " frontier=" << next.size() << '\n';
        current.swap(next);
    }
    if (filled != n) throw std::runtime_error("Incomplete PDB");
    fs::create_directories(dir);
    size_t step = chunks ? CHUNK : n;
    for (size_t offset = 0, part = 0; offset < n; offset += step, ++part) {
        std::ostringstream filename;
        filename << name << ".ranked";
        if (chunks) filename << "." << std::setfill('0') << std::setw(3) << part;
        filename << ".bin";
        fs::path path = dir / filename.str();
        fs::path temp = path.string() + ".tmp";
        std::ofstream out(temp, std::ios::binary | std::ios::trunc);
        out.write(reinterpret_cast<const char*>(dist.data()+offset), std::min(step, size_t(n)-offset));
        out.close();
        if (!out) throw std::runtime_error("Cannot write " + temp.string());
        fs::rename(temp, path);
    }
    std::cerr << "Finished " << name << ": " << n << " bytes\n";
}

int main(int argc, char** argv) {
    try {
        for (int p=0;p<16;++p) {
            if (p%4) adjacency[p] |= bit(p-1);
            if (p%4!=3) adjacency[p] |= bit(p+1);
            if (p/4) adjacency[p] |= bit(p-4);
            if (p/4!=3) adjacency[p] |= bit(p+4);
        }
        if (argc < 3 || argc > 4) throw std::runtime_error("Usage: generate_pdb 663|87 OUTPUT_DIR [group-index]");
        std::string mode=argv[1];
        std::vector<std::vector<int>> groups;
        if (mode=="663") groups={{0,1,2,3,4,5},{8,9,10,12,13,14},{6,7,11}};
        else if (mode=="87") groups={{0,1,2,3,4,5,6,7},{8,9,10,11,12,13,14}};
        else throw std::runtime_error("Unknown partition");
        if (argc==4) {
            size_t i=std::stoul(argv[3]);
            generate(groups.at(i),argv[2],mode=="87");
        } else for (const auto& group:groups) generate(group,argv[2],mode=="87");
        return 0;
    } catch (const std::exception& e) { std::cerr << e.what() << '\n'; return 1; }
}
