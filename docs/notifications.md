# Notifications

The car's own screen shows only the notifications of its own apps. The open drawer's second page shows everyone's:
the bell in the header, or a swipe right (left where a swipe right closes the drawer), brings it in. The sliders and
the trips deck keep their own drags.

The page is Android's own list, so it survives this app being killed, and dismissing here dismisses everywhere. It comes app by app
(the app with the newest first, its name over its own), and within an app conversation by conversation. Left out:
running services, the route, the player, downloads under way, notifications their app marked as minimal, and a group's
summary while its members show. With **Settings › Messages › Show the text** off, a message only says who wrote.

**It empties when the car is started again.** A reboot does that by itself. The head unit may only sleep between drives,
so the ignition coming back on after at least 20 s off dismisses what was there when it went off.

## Not losing any

The overlay service, which is always on, runs `NotificationWatch` every 30 s, drawer out or not:

- it compares the list with Android's, so a missed event costs one round and no notification;
- if the link to Android is down (`NotificationListenerService` not bound), it asks for it again, and from the second
  round makes Android look for its missing listeners (a change to one of this app's components does that);
- it asks WhatsApp Automotive for its status, which starts that app if its process is gone. That app then announces
  whatever is unread since the phone came into the car and has no notification.

What it cannot bring back: a notification its own app has withdrawn, and the access itself when someone takes it away
(the page says so).
