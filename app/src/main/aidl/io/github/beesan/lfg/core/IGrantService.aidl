// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core;

// What LFG asks of the process Shizuku starts for it, as the shell user: the two grants, and no more.
interface IGrantService {
    // Shizuku's own number for ending the process.
    void destroy() = 16777114;

    // Gives LFG both of Grants' grants; what the commands said, empty when both worked.
    String grant() = 1;
}
