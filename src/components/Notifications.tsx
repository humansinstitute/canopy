import type { NotificationItem } from "../lib/notifications";
import { notificationThreadTarget } from "../lib/notifications";
import { Avatar, useProfile } from "./Avatar";
import type { OpenThread } from "../lib/threading";
import { reactionChoiceOf, reactionLabel } from "../lib/reactions";
import { ReactionGlyph } from "./Reactions";
import { EmojiText } from "./NostrReferences";

const labels = { mention: "mentioned you", reply: "replied to a thread", reaction: "reacted to your note", repost: "reposted your note" } as const;

function NotificationRow({ item, onOpenThread }: { item: NotificationItem; onOpenThread: OpenThread }) {
  const { event, type } = item;
  const profile = useProfile(event.pubkey);
  const target = notificationThreadTarget(event);
  const reaction = type === "reaction" ? reactionChoiceOf(event) : undefined;
  const reactionText = reaction ? reactionLabel(reaction) : event.content.trim() || "Like";
  return (
    <button className="notification" type="button" disabled={!target} onClick={() => target && onOpenThread(target)} aria-label={type === "reaction" ? `${profile.name} reacted ${reactionText} to your note` : undefined}>
      <Avatar pubkey={event.pubkey} size="small" />
      <div className="notification-copy">
        <strong>{profile.name} {labels[type]}</strong>
        {type === "reaction"
          ? <p className="notification-reaction">{reaction ? <ReactionGlyph choice={reaction} /> : <span className="emoji-shortcode">{event.content.slice(0, 40)}</span>}</p>
          : event.content && <p><EmojiText text={event.content.slice(0, 180)} tags={event.tags} /></p>}
      </div>
      <span className="notification-arrow" aria-hidden="true">›</span>
    </button>
  );
}

export function Notifications({ items, onOpenThread }: { items: NotificationItem[]; onOpenThread: OpenThread }) {
  if (!items.length) return <div className="empty-state"><span>◌</span><h2>All quiet here</h2><p>Mentions, replies, reactions and reposts from the last two weeks will appear here.</p></div>;
  return (
    <section className="notification-list" aria-label="Recent notifications">
      <p className="local-note">Unread state lives only in this browser. Canopy does not send push notifications.</p>
      {items.map((item) => <NotificationRow item={item} onOpenThread={onOpenThread} key={item.event.id} />)}
    </section>
  );
}

