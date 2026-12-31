package com.my.dial;

import android.os.Build;
import android.view.View;

/**
 * A popup menu's predictive back (Dial's menuPredictiveBack / HeldContextMenu): the swipe's progress is told to
 * the menu, which folds toward its button (or lets the lifted item go part of the way home); letting go closes
 * it, giving up opens it out again. Through reflection, so it builds on any android.jar; where it cannot be
 * had, Back simply closes the menu (the popup's dismiss is routed to the animated close).
 */
final class MenuBackHook {
    interface Cb {
        void progress(float p);
        void commit();
        void cancel();
    }

    private MenuBackHook() { }

    static void attach(final View root, final Cb cb) {
        if (Build.VERSION.SDK_INT < 33) return;
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private Object dispatcher, callback;

            @Override public void onViewAttachedToWindow(View v) {
                try {
                    dispatcher = View.class.getMethod("findOnBackInvokedDispatcher").invoke(root);
                    if (dispatcher == null) return;
                    Class<?> dispatcherType = Class.forName("android.window.OnBackInvokedDispatcher");
                    Class<?> callbackType = Class.forName("android.window.OnBackInvokedCallback");
                    Class<?> type = Build.VERSION.SDK_INT >= 34
                            ? Class.forName("android.window.OnBackAnimationCallback") : callbackType;
                    callback = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                            new java.lang.reflect.InvocationHandler() {
                                @Override public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] args) {
                                    String n = m.getName();
                                    if (n.equals("onBackProgressed")) cb.progress(progressOf(args[0]));
                                    else if (n.equals("onBackInvoked")) cb.commit();
                                    else if (n.equals("onBackCancelled")) cb.cancel();
                                    else if (n.equals("hashCode")) return System.identityHashCode(proxy);
                                    else if (n.equals("equals")) return proxy == args[0];
                                    else if (n.equals("toString")) return "DialMenuBackCallback";
                                    return null;
                                }
                            });
                    // PRIORITY_OVERLAY: ahead of the popup's own dismiss-on-back.
                    dispatcherType.getMethod("registerOnBackInvokedCallback", int.class, callbackType)
                            .invoke(dispatcher, 1000000, callback);
                } catch (Throwable t) {
                    callback = null;
                }
            }

            @Override public void onViewDetachedFromWindow(View v) {
                try {
                    if (dispatcher != null && callback != null) {
                        Class<?> dispatcherType = Class.forName("android.window.OnBackInvokedDispatcher");
                        Class<?> callbackType = Class.forName("android.window.OnBackInvokedCallback");
                        dispatcherType.getMethod("unregisterOnBackInvokedCallback", callbackType).invoke(dispatcher, callback);
                    }
                } catch (Throwable ignored) {
                }
                dispatcher = null;
                callback = null;
            }
        });
    }

    private static float progressOf(Object event) {
        try {
            return (Float) event.getClass().getMethod("getProgress").invoke(event);
        } catch (Throwable t) {
            return 0f;
        }
    }
}
