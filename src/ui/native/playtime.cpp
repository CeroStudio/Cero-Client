#include "playtime.hpp"

#include <algorithm>
#include <chrono>

void Playtime::begin(const std::string& game, Save save) {
    end(game);
    auto count = std::make_unique<Count>();
    count->thread = std::thread([count = count.get(), save = std::move(save)] {
        using namespace std::chrono;
        constexpr seconds kEvery(60);
        constexpr seconds kLongest(120); // the computer slept
        auto last = steady_clock::now();
        std::unique_lock<std::mutex> lock(count->mutex);
        for (bool over = false; !over;) {
            over = count->wake.wait_for(lock, kEvery, [count] { return count->over; });
            const auto passed = duration_cast<seconds>(steady_clock::now() - last);
            last += passed; // the rest of the second is for the next time
            if (passed.count() > 0) save(static_cast<long>(std::min(passed, kLongest).count()));
        }
    });
    const std::lock_guard<std::mutex> lock(mutex_);
    counts_[game] = std::move(count);
}

void Playtime::end(const std::string& game) {
    std::unique_ptr<Count> count;
    {
        const std::lock_guard<std::mutex> lock(mutex_);
        const auto found = counts_.find(game);
        if (found == counts_.end()) return;
        count = std::move(found->second);
        counts_.erase(found);
    }
    {
        const std::lock_guard<std::mutex> lock(count->mutex);
        count->over = true;
    }
    count->wake.notify_one();
    count->thread.join();
}

void Playtime::end_all() {
    for (;;) {
        std::string game;
        {
            const std::lock_guard<std::mutex> lock(mutex_);
            if (counts_.empty()) return;
            game = counts_.begin()->first;
        }
        end(game);
    }
}
