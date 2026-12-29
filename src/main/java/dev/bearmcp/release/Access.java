package dev.bearmcp.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;

/** Immutable policy snapshots. ERP permission is always checked separately. */
final class Access {
    record Event(long time, String actor, String action, String target, String detail) {}
    record Application(String id, String user, String tool, String site, String reason, int minutes,
                       long created, String state, long until, String note) {
        String effective(long now) {
            return state.equals("APPROVED") && now >= until ? "EXPIRED" : state;
        }
        Application next(String status, long expiry, String comment) {
            return new Application(id,user,tool,site,reason,minutes,created,status,expiry,comment);
        }
    }
    record Policy(Map<String,String> roles, List<Application> applications, List<Event> events) {
        static Policy initial() {
            return new Policy(Map.of("lin","operator","mei","operator"), List.of(), List.of());
        }

        long permittedUntil(Catalog.Tool t, String user, String site, long now) {
            if (t.allows(user)) return Long.MAX_VALUE;
            if (t.audience().equals("warehouse") && "warehouse".equals(roles.get(user))) return Long.MAX_VALUE;
            if (!t.audience().equals("approval")) return 0;
            return applications.stream().filter(a -> a.tool.equals(t.name()) && a.user.equals(user)
                    && a.site.equals(site) && a.effective(now).equals("APPROVED"))
                    .mapToLong(Application::until).findFirst().orElse(0);
        }

        Policy event(String actor, String action, String target, String detail) {
            var log = new ArrayList<Event>();
            log.add(new Event(System.currentTimeMillis(),actor,action,target,detail));
            log.addAll(events.subList(0, Math.min(499, events.size())));
            return new Policy(roles, applications, List.copyOf(log));
        }

        Policy assign(String user, String role) {
            require(roles.containsKey(user),400,"UNKNOWN_ACCOUNT");
            var map = new TreeMap<>(roles);
            String old = map.put(user,role);
            return new Policy(Map.copyOf(map),applications,events)
                    .event("owner","ROLE",user,old+" → "+role);
        }

        Policy apply(String user, String site, String tool, String reason, int minutes, long now) {
            require(roles.containsKey(user),403,"OPERATOR_REQUIRED");
            for (var a : applications) {
                if (a.user.equals(user) && a.site.equals(site) && a.tool.equals(tool))
                    require(!Set.of("PENDING","APPROVED").contains(a.effective(now)),409,"DUPLICATE");
            }
            var list = new ArrayList<Application>();
            list.add(new Application(token(),user,tool,site,reason,minutes,now,"PENDING",0,""));
            list.addAll(applications);
            return new Policy(roles, List.copyOf(list),events).event(user,"REQUEST",tool,site+" / "+minutes+" min");
        }

        Policy decide(String id, String action, int minutes, String note, long now) {
            var list = new ArrayList<>(applications);
            for (int i=0;i<list.size();i++) {
                var a = list.get(i);
                if (!a.id.equals(id)) continue;
                boolean revoke = action.equals("REVOKED");
                require(a.effective(now).equals(revoke ? "APPROVED":"PENDING"),409,"NOT_ACTIONABLE");
                boolean approve = action.equals("APPROVED");
                require(!approve || minutes > 0 && minutes <= a.minutes,400,"INVALID_DURATION");
                long until = approve ? now+minutes*60_000L : 0;
                list.set(i,a.next(action,until,note));
                return new Policy(roles,List.copyOf(list),events).event("owner",action,a.tool,
                        a.user+" / "+a.site+(approve ? " / "+minutes+" min":"")+" / "+note);
            }
            throw new Failure(404,"REQUEST_NOT_FOUND");
        }

        Policy retire(String tool) {
            long now=System.currentTimeMillis();
            var list=applications.stream().map(a->a.tool.equals(tool) &&
                    Set.of("APPROVED","PENDING").contains(a.effective(now)) ?
                    a.next("RETIRED",0,"工具已停用") : a).toList();
            return new Policy(roles,list,events);
        }
    }

    static int minutes(ObjectNode b) {
        var n=b.path("minutes");
        require(n.isInt() && n.asInt()>=1 && n.asInt()<=480,400,"INVALID_DURATION");
        return n.intValue();
    }

    static String text(ObjectNode b,String key) {
        String s=field(b,key,"[^\\p{Cntrl}]{1,100}").strip();
        require(!s.isBlank(),400,"EMPTY_TEXT");
        return s;
    }
}
