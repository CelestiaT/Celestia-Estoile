// SPDX-License-Identifier: GPL-2.0-or-later
// Debian KWin 6.3.6, single nested output. CursorDelegateQPainter sets
// the clip in logical coordinates without setting ItemRendererQPainter's
// logical window. The next repaint then misses the old cursor pixels.
#include <QtGui/QPainter>
#include <dlfcn.h>

namespace KWin {
class Output {
public:
    QSize pixelSize() const;
    QRect geometry() const;
};
class Workspace {
public:
    static Workspace *_self;
    Output *activeOutput() const;
};
}

void QPainter::setClipRegion(const QRegion &region, Qt::ClipOperation op)
{
    using Clip = void (*)(QPainter *, const QRegion &, Qt::ClipOperation);
    static auto clip = reinterpret_cast<Clip>(dlsym(RTLD_NEXT,
        "_ZN8QPainter13setClipRegionERK7QRegionN2Qt13ClipOperationE"));
    if (!clip) qFatal("Missing Qt 6 QPainter::setClipRegion");

    // Only the two QPainter delegates in libkwin use this call. Exclude Qt
    // internals, decorations, offscreen cursors and non-output-sized images.
    auto *workspace = KWin::Workspace::_self;
    if (workspace && op == Qt::ReplaceClip && isActive() && device()->devType() == QInternal::Image) {
        const auto *output = workspace->activeOutput();
        if (output && viewport().size() == output->pixelSize()) {
            Dl_info caller{}, kwin{};
            if (dladdr(__builtin_return_address(0), &caller) &&
                dladdr(&KWin::Workspace::_self, &kwin) && caller.dli_fbase == kwin.dli_fbase) {
                const QRect logical = output->geometry();
                if (!logical.isEmpty() && logical.size() != viewport().size()) {
                    if (!viewTransformEnabled()) setWindow(logical);
                    setRenderHint(SmoothPixmapTransform);
                }
            }
        }
    }
    clip(this, region, op);
}
