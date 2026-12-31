# Messages

New WhatsApp messages show as a card over any app, as on Android Auto: who wrote, every unread message of that
conversation (more than fit scroll), and four buttons. The card is always at the top of the screen; the assistant's
Close button, when both are up, sits at its left. They come
from [WhatsApp Automotive](https://github.com/carlosrpg/WhatsApp-Automotive), which must be installed and signed with
the same key; **Settings › App update** installs and updates it, as it does Waze. That app decides who may see a message: only while the phone of the person it is for is connected to the
car by Bluetooth. When the phone leaves, the notification goes and the card with it.

- **Read aloud** uses the assistant's voice, as do the announcements: the words go to the Gemini model the conversations are held with, so it is always the same voice (Google keeps them as it does a conversation): the one picked under **Voice** in the assistant's settings, where a tap also lets you hear it. When that model fails, Gemini's speech model reads them (ten times a day with a free key), then the car's own voice (which goes first with **Use the car's own voice for messages** on). Without a Gemini key or internet the car's own voice reads them and nothing is sent. The music is turned down meanwhile. A voice message is played instead (fetched from WhatsApp Automotive), from the card, the notifications panel, or when the assistant is asked (`whatsapp_play_voice`).
- **Reply** starts the assistant, which asks what to answer, then reads the answer back and asks for a yes in one
  sentence, and sends it only on that yes. The message goes to Gemini for this. Without a Gemini key the answer is dictated and sent with a tap.
- **Mark as read** does so in WhatsApp too. A tap on the message opens the chat.
- **Mute** mutes the conversation in WhatsApp itself for eight hours, on the phone as well. Not shown where that would do
  nothing (muted already, your own chat, a group you have left): the other buttons take its place.

A message from a group the person has muted still shows, for half as long and with no buttons; it is never announced. Settings → Messages → Show muted groups switches these off altogether, in the notifications panel too.

**Settings › Messages › Assistant announces messages** (off by default) has the assistant speak up for each new
message: "You have a message from Ana. Do you want me to read it?", then it chimes and listens for six seconds. When the answer was unclear, or the microphone gave no sound, it says so and asks once more. On a yes it reads
the message, or plays a voice message (fetched from WhatsApp Automotive and played on the car, music paused), then
asks "Do you want to reply?". On a yes the answer is taken by voice as with **Reply**; without a Gemini key it is
dictated, read back as "Your message: … Shall I send it?" and sent only on another yes. Silence ends it at the first question; after that, where an answer is expected, it asks once more first. The card's
Stop ends it too. It stays quiet while the driver is already talking to the assistant. What the same person writes meanwhile is read along, not asked about again.

The card goes after 15 seconds. It does not show over CarPlay or Android Auto, where the phone announces the same
message. **Settings › Messages** turns the cards, or the text on them, off. The debug log never holds message text.

The assistant has `whatsapp_chats`, `whatsapp_messages` and `whatsapp_send`; sending passes the same confirm gate as
switching off a safety function. `messages/VoiceProvider` gives WhatsApp Automotive one sentence of dictation, since the
assistant holds the microphone on this car. An app signed with the same key asks for it with `call("dictate")`, and can
end it early with `call("stop")`, also while it waits its turn, asks to say it again or is being written down: the
microphone closes, the music comes back and the waiting call returns with no text. `stop` answers `ok` false when nothing
was being dictated, and never ends a conversation or a question to be answered with yes or no. It ends whichever dictation
is under way, whoever asked for it. A recording already on its way to Gemini cannot be called back; its answer is dropped.

`place_call` calls someone in the app the driver named, else in the remembered `call_app` (with none, the assistant asks
and remembers). On WhatsApp the call goes out with nothing opened: the contact's name as WhatsApp has it is asked back by
voice first, and only a spoken yes calls. A card shows the call and its **End call** button over any app. Other apps are
opened, with the number filled in when there is one, and their call button is pressed after a yes.

When nobody on WhatsApp has the name said, for a call or a message, the assistant's model gets the names of all contacts
(without numbers) and picks the likeliest, or asks: it heard the driver, and a name is written many ways. Those names go
to Google. The question before a call or a message always says whom it is for.

When a call or a message does not go out, the debug log in the settings shows why, under "assistant calls and WhatsApp":
the name as the assistant heard it, the names found, how many names the model was given, how many chats and contacts
WhatsApp had loaded, the state of its page and the error. Names are shown there, phone numbers only by their last four
digits.
