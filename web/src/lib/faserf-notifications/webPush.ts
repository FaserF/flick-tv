export interface WebPushSubscribeOptions {
  vapidPublicKey: string;
  serviceWorkerPath?: string;
  onSubscription?: (subscription: PushSubscriptionJSON) => Promise<void> | void;
}

function urlBase64ToUint8Array(base64String: string): Uint8Array {
  const padding = '='.repeat((4 - (base64String.length % 4)) % 4);
  const base64 = (base64String + padding).replace(/-/g, '+').replace(/_/g, '/');
  const raw = atob(base64);
  const output = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) output[i] = raw.charCodeAt(i);
  return output;
}

export class WebPushManager {
  static isSupported(): boolean {
    return typeof window !== 'undefined' && 'Notification' in window && 'serviceWorker' in navigator && 'PushManager' in window;
  }

  static async requestPermission(): Promise<NotificationPermission> {
    if (typeof window === 'undefined' || !('Notification' in window)) return 'denied';
    if (Notification.permission === 'granted') return 'granted';
    return Notification.requestPermission();
  }

  static async subscribe(options: WebPushSubscribeOptions): Promise<PushSubscriptionJSON | null> {
    if (!this.isSupported()) return null;
    const perm = await this.requestPermission();
    if (perm !== 'granted') return null;
    const reg = await navigator.serviceWorker.register(options.serviceWorkerPath ?? './sw.js');
    await navigator.serviceWorker.ready;
    const existing = await reg.pushManager.getSubscription();
    const sub = existing ?? await reg.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: urlBase64ToUint8Array(options.vapidPublicKey) as unknown as BufferSource,
    });
    const json = sub.toJSON();
    if (options.onSubscription) await options.onSubscription(json);
    return json;
  }

  static listenServiceWorkerMessages(
    handler: (payload: { type: string; notificationId?: string; action?: string; replyText?: string }) => void,
  ): () => void {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return () => {};
    const listener = (event: MessageEvent) => {
      if (event.data && typeof event.data === 'object' && typeof event.data.type === 'string') {
        handler(event.data);
      }
    };
    navigator.serviceWorker.addEventListener('message', listener);
    return () => navigator.serviceWorker.removeEventListener('message', listener);
  }
}
