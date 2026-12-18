// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once
namespace Estoile {
void registerDevices();
void setInputEnabled(bool finger, bool pencil);
bool mapPen(int phase, float &x, float &y, float &pressure);
}
