// Fork: the Windows 11 snap layouts on the window's own Maximize button (ForkNativeCaption.kt).
//
// Ported from BitChord Desktop Revived v1.10.1 (#221, native_caption.cpp) and cut down to what this
// fork's frame lacks. window_jni.cpp already gives Compose the whole window (WM_NCCALCSIZE), hit-tests
// the resize border and hands caption drags to the system move loop (Aero Snap), so none of that is
// repeated here, and WM_NCCALCSIZE is not touched: the client, the extended frame and with them Mica
// and Acrylic stay exactly as window_jni.cpp sets them. Revived's own copy answered HTCLIENT over its
// buttons, which never shows the flyout; the shell only offers the layouts while WM_NCHITTEST says
// HTMAXBUTTON under the pointer, and that is the one thing this file adds.
//
// The button stays a Compose drawing (the green dot of DesktopWindowButtons). Compose decides when
// the pointer is on it — so a player sheet, dialog or menu over the dot keeps it a plain client area —
// and arms this side; from the next hit test on, the dot's rectangle answers HTMAXBUTTON until the
// pointer leaves it ("latched"), because from then on the pointer is non-client and Compose no longer
// sees it. A press there maximizes or restores through WM_SYSCOMMAND, as DesktopWindowsFrame does.

#define _WIN32_WINNT 0x0A00
#define NOMINMAX
#define WIN32_LEAN_AND_MEAN

#include <jni.h>
#include <windows.h>
#include <windowsx.h>

#include <atomic>
#include <cstdint>
#include <mutex>
#include <new>

namespace {

constexpr wchar_t FORK_CHILD_PROPERTY[] = L"BitChord.ForkCaptionChild";

JavaVM* g_vm = nullptr;
jclass g_class = nullptr;
jmethodID g_on_hover = nullptr;

HWND g_caption_window = nullptr;
WNDPROC g_caption_original = nullptr;

/** Set from Compose: the pointer is on the dot, as Compose's own hit test sees it. */
std::atomic<bool> g_armed{false};
/** The pointer is on the dot as a non-client HTMAXBUTTON; held until it leaves the rectangle. */
std::atomic<bool> g_latched{false};
/** A press began on the button, so its release acts. */
std::atomic<bool> g_pressed{false};

std::mutex g_rect_mutex;
RECT g_rect{};  // client pixels, the coordinates Compose's boundsInWindow reports

/**
 * Tells Compose whether the button is held as non-client, so the dot keeps its hover glyph while
 * Compose itself sees the pointer gone. Called on the window's thread (AWT's toolkit thread, a Java
 * thread); the Kotlin side only queues the change for the event thread.
 */
void notify_hover(bool on) {
    if (g_vm == nullptr || g_class == nullptr || g_on_hover == nullptr) return;
    JNIEnv* env = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) return;
    env->CallStaticVoidMethod(g_class, g_on_hover, on ? JNI_TRUE : JNI_FALSE);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void set_latched(bool on) {
    if (g_latched.exchange(on) != on) notify_hover(on);
}

/**
 * Whether the screen point is the Maximize button. Only after Compose armed it, or while it is
 * still held: an unarmed rectangle is never a button, so whatever covers the dot keeps its clicks.
 */
bool on_button(HWND window, POINT screen) {
    if (!g_armed.load() && !g_latched.load()) return false;
    RECT rect{};
    {
        std::lock_guard<std::mutex> lock(g_rect_mutex);
        rect = g_rect;
    }
    POINT client = screen;
    const bool inside = IsRectEmpty(&rect) == FALSE && ScreenToClient(window, &client) != FALSE &&
        PtInRect(&rect, client) != FALSE;
    set_latched(inside);
    return inside;
}

LRESULT call_caption_original(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
    WNDPROC original = g_caption_original;
    return original != nullptr
        ? CallWindowProcW(original, window, message, wparam, lparam)
        : DefWindowProcW(window, message, wparam, lparam);
}

LRESULT CALLBACK child_proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
    auto original = reinterpret_cast<WNDPROC>(GetPropW(window, FORK_CHILD_PROPERTY));
    if (original == nullptr) return DefWindowProcW(window, message, wparam, lparam);
    if (message == WM_NCHITTEST) {
        // Compose may draw in a child window (AWT's heavyweight canvas) that covers the whole
        // client, and the system asks the window under the pointer first. HTTRANSPARENT passes the
        // question on to the frame below, which answers HTMAXBUTTON; the shell reads the snap
        // layouts off that answer.
        HWND parent = g_caption_window;
        const POINT screen{GET_X_LPARAM(lparam), GET_Y_LPARAM(lparam)};
        if (parent != nullptr && on_button(parent, screen)) return HTTRANSPARENT;
    }
    if (message == WM_NCDESTROY) {
        RemovePropW(window, FORK_CHILD_PROPERTY);
        SetWindowLongPtrW(window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(original));
    }
    return CallWindowProcW(original, window, message, wparam, lparam);
}

void attach_child(HWND child) {
    if (!IsWindow(child) || GetPropW(child, FORK_CHILD_PROPERTY) != nullptr) return;
    DWORD pid = 0;
    GetWindowThreadProcessId(child, &pid);
    if (pid != GetCurrentProcessId()) return;
    const auto current = reinterpret_cast<WNDPROC>(GetWindowLongPtrW(child, GWLP_WNDPROC));
    if (current == nullptr || current == child_proc) return;
    // Recorded before the swap, as install_frame does: a message can arrive in between.
    if (!SetPropW(child, FORK_CHILD_PROPERTY, reinterpret_cast<HANDLE>(current))) return;
    SetLastError(0);
    const auto previous = reinterpret_cast<WNDPROC>(
        SetWindowLongPtrW(child, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(child_proc)));
    if (previous == nullptr && GetLastError() != 0) {
        RemovePropW(child, FORK_CHILD_PROPERTY);
        return;
    }
    if (previous != current) SetPropW(child, FORK_CHILD_PROPERTY, reinterpret_cast<HANDLE>(previous));
}

BOOL CALLBACK attach_child_each(HWND child, LPARAM) {
    attach_child(child);
    return TRUE;
}

void reset_pointer() {
    g_pressed.store(false);
    set_latched(false);
}

LRESULT CALLBACK caption_proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
    switch (message) {
        case WM_NCHITTEST: {
            // window_jni.cpp's frame_proc (below this one) answers first: its resize border wins
            // over the dot where they meet, and only a plain client point can become the button.
            const LRESULT hit = call_caption_original(window, message, wparam, lparam);
            if (hit != HTCLIENT) {
                set_latched(false);
                return hit;
            }
            const POINT screen{GET_X_LPARAM(lparam), GET_Y_LPARAM(lparam)};
            return on_button(window, screen) ? HTMAXBUTTON : hit;
        }
        case WM_NCMOUSEMOVE:
            if (wparam == HTMAXBUTTON) {
                // Non-client moves get no leave message unless asked for; without it the dot
                // would keep its glyph after the pointer left the window from it.
                TRACKMOUSEEVENT track{sizeof(TRACKMOUSEEVENT), TME_LEAVE | TME_NONCLIENT, window, 0};
                TrackMouseEvent(&track);
            }
            break;
        case WM_NCMOUSELEAVE:
            reset_pointer();
            break;
        case WM_NCLBUTTONDOWN:
        case WM_NCLBUTTONDBLCLK:
            if (wparam == HTMAXBUTTON) {
                // Taken here: DefWindowProc would track the press itself and paint the legacy
                // button over the dot. The action waits for the release, as a caption button's does.
                g_pressed.store(true);
                return 0;
            }
            break;
        case WM_NCLBUTTONUP:
            if (wparam == HTMAXBUTTON) {
                if (g_pressed.exchange(false)) {
                    PostMessageW(window, WM_SYSCOMMAND, IsZoomed(window) ? SC_RESTORE : SC_MAXIMIZE, 0);
                }
                return 0;
            }
            break;
        case WM_CAPTURECHANGED:
            g_pressed.store(false);
            break;
        case WM_ACTIVATE:
            if (LOWORD(wparam) == WA_INACTIVE) reset_pointer();
            break;
        case WM_PARENTNOTIFY:
            if (LOWORD(wparam) == WM_CREATE) attach_child(reinterpret_cast<HWND>(lparam));
            break;
        case WM_NCDESTROY: {
            WNDPROC original = g_caption_original;
            g_caption_window = nullptr;
            g_caption_original = nullptr;
            g_armed.store(false);
            g_latched.store(false);
            if (original != nullptr) {
                SetWindowLongPtrW(window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(original));
                return CallWindowProcW(original, window, message, wparam, lparam);
            }
            return DefWindowProcW(window, message, wparam, lparam);
        }
        default:
            break;
    }
    return call_caption_original(window, message, wparam, lparam);
}

}  // namespace

extern "C" {

/**
 * Subclasses the frame on top of window_jni.cpp's frame_proc, so it must come after
 * DesktopWindowsFrame.install: put in first, install_frame would chain beneath it and a later
 * detach would cut frame_proc out. There is no detach; the subclass goes with the window.
 */
JNIEXPORT jboolean JNICALL
Java_com_music_bitchord_desktop_ForkNativeCaption_nativeAttach(JNIEnv* env, jclass clazz, jlong handle) {
    if (g_vm == nullptr) env->GetJavaVM(&g_vm);
    if (g_class == nullptr && clazz != nullptr) {
        g_class = reinterpret_cast<jclass>(env->NewGlobalRef(clazz));
        if (g_class != nullptr) {
            g_on_hover = env->GetStaticMethodID(g_class, "onNativeHover", "(Z)V");
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                g_on_hover = nullptr;
            }
        }
    }
    HWND window = reinterpret_cast<HWND>(static_cast<intptr_t>(handle));
    if (window == nullptr || !IsWindow(window)) return JNI_FALSE;
    if (g_caption_window == window && g_caption_original != nullptr) return JNI_TRUE;
    if (g_caption_window != nullptr) return JNI_FALSE;  // one main window; never moved to another

    const auto current = reinterpret_cast<WNDPROC>(GetWindowLongPtrW(window, GWLP_WNDPROC));
    if (current == nullptr) return JNI_FALSE;
    g_caption_original = current;
    g_caption_window = window;
    SetLastError(0);
    const auto previous = reinterpret_cast<WNDPROC>(
        SetWindowLongPtrW(window, GWLP_WNDPROC, reinterpret_cast<LONG_PTR>(caption_proc)));
    if (previous == nullptr && GetLastError() != 0) {
        g_caption_original = nullptr;
        g_caption_window = nullptr;
        return JNI_FALSE;
    }
    if (previous != current) g_caption_original = previous;
    EnumChildWindows(window, attach_child_each, 0);
    return JNI_TRUE;
}

/**
 * Compose's view of the dot: whether the pointer is on it, and where it is in client pixels. The
 * rectangle is kept while disarmed, since a held button still needs it; an empty one ends it.
 */
JNIEXPORT void JNICALL
Java_com_music_bitchord_desktop_ForkNativeCaption_nativeArm(
    JNIEnv*, jclass, jboolean on, jint left, jint top, jint right, jint bottom) {
    HWND window = g_caption_window;
    if (window == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(g_rect_mutex);
        g_rect = RECT{left, top, right, bottom};
    }
    g_armed.store(on == JNI_TRUE);
    // A canvas made after the attach (a recreated peer) is picked up the next time the dot is hovered.
    if (on == JNI_TRUE) EnumChildWindows(window, attach_child_each, 0);
}

}  // extern "C"
