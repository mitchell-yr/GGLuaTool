#include "fixture.h"
// Must be rejected by the fixture's explicit type restriction.
int main() {
    review::Library data;
    return data.address<float>(0) ? 0 : 1;
}
