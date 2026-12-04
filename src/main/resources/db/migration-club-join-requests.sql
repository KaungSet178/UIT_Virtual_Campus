-- Club join requests: joining a club now waits for the club leader's approval.
-- PENDING  = the student asked to join; REJECTED = the leader turned the request down.
ALTER TABLE public.club_memberships
    DROP CONSTRAINT IF EXISTS club_memberships_status_ck;

ALTER TABLE public.club_memberships
    ADD CONSTRAINT club_memberships_status_ck
        CHECK (status IN ('PENDING', 'ACTIVE', 'LEFT', 'SUSPENDED', 'REJECTED'));
