'use client';

import React, { useState, useEffect, useCallback, useRef, Suspense } from 'react';
import { useParams, useRouter } from 'next/navigation';
import {
  Share2,
  Upload,
  ArrowLeft,
  Loader2,
  AlertCircle,
  Clock,
  LogIn,
  UserCheck,
  RefreshCw,
  Check,
  X,
} from 'lucide-react';
import { Header } from '../../../components/Header';
import { AuthModal } from '../../../components/AuthModal';
import { RoomGallery } from '../../../components/RoomGallery';
import { PhotoUploader } from '../../../components/PhotoUploader';
import { RoomInviteModal } from '../../../components/RoomInviteModal';
import { roomService } from '../../../services/roomService';
import { useAuth } from '../../../context/AuthContext';
import { Room, RoomRole, MemberRequest } from '../../../types';

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function RoomWorkspaceContent() {
  const params = useParams();
  const router = useRouter();
  const rawRoomId = (params?.roomId as string) || '';
  const roomId = decodeURIComponent(rawRoomId).trim();
  const { user: currentUser, logout } = useAuth();

  const [showAuthModal, setShowAuthModal] = useState(false);
  const [authMode, setAuthMode] = useState<'login' | 'register'>('login');
  const [reloadTrigger, setReloadTrigger] = useState(0);

  const [room, setRoom] = useState<Room | null>(null);
  const [isLoadingRoom, setIsLoadingRoom] = useState(Boolean(roomId));
  const [roomError, setRoomError] = useState<{ status: number; message: string } | null>(null);
  const [userRole, setUserRole] = useState<RoomRole>('MEMBER');
  const [joinRequests, setJoinRequests] = useState<MemberRequest[]>([]);
  const [isRefreshingRequests, setIsRefreshingRequests] = useState(false);
  const [requestsError, setRequestsError] = useState<string | null>(null);
  const [updatingMemberId, setUpdatingMemberId] = useState<string | null>(null);
  const requestsSectionRef = useRef<HTMLElement | null>(null);

  // Modals
  const [showInviteModal, setShowInviteModal] = useState(false);
  const [showUploadModal, setShowUploadModal] = useState(false);

  useEffect(() => {
    let active = true;
    if (roomId) {
      const isUuid = UUID_REGEX.test(roomId);
      const roomPromise = isUuid
        ? roomService.getRoom(roomId)
        : roomService.getRoomByInviteCode(roomId);

      roomPromise
        .then((data) => {
          if (active) {
            if (!isUuid && data.id) {
              router.replace(`/rooms/${data.id}`);
            }
            setRoom(data);
            if (data.userRole) {
              setUserRole(data.userRole);
            }
            setRoomError(null);
            setIsLoadingRoom(false);
          }
        })
        .catch((err: unknown) => {
          if (active) {
            setIsLoadingRoom(false);
            const status = (err as { status?: number })?.status || 404;
            let message = (err as Error).message;

            if (status === 404 || status === 400) {
              message = 'This event room does not exist or may have been deleted.';
            } else if (status === 401) {
              message = 'Please sign in with your email and password to view this room.';
            } else if (status === 403) {
              message = 'You are not yet an approved member of this event room. If you already requested access, please wait for host approval.';
            }
            setRoomError({ status, message });
          }
        });
    }

    return () => {
      active = false;
    };
  }, [roomId, router, currentUser, reloadTrigger]);

  const leaderRoomId = room?.userRole === 'LEADER' ? room.id : null;

  const fetchJoinRequests = useCallback(async (targetRoomId: string, showSpinner = false) => {
    if (showSpinner) {
      setIsRefreshingRequests(true);
    }
    try {
      const requests = await roomService.getJoinRequests(targetRoomId);
      setJoinRequests(requests);
      setRequestsError(null);
    } catch (err: unknown) {
      setRequestsError((err as Error).message || 'Unable to load guest access requests.');
    } finally {
      if (showSpinner) {
        setIsRefreshingRequests(false);
      }
    }
  }, []);

  // Poll pending join requests for the host so newly submitted selfie requests appear automatically.
  useEffect(() => {
    if (!leaderRoomId) {
      return;
    }

    const initialFetch = setTimeout(() => {
      void fetchJoinRequests(leaderRoomId, true);
    }, 0);

    const intervalId = setInterval(() => {
      void fetchJoinRequests(leaderRoomId);
    }, 4000);

    const handleFocusOrVisibility = () => {
      if (document.visibilityState === 'visible') {
        void fetchJoinRequests(leaderRoomId);
      }
    };

    window.addEventListener('focus', handleFocusOrVisibility);
    document.addEventListener('visibilitychange', handleFocusOrVisibility);

    return () => {
      clearTimeout(initialFetch);
      clearInterval(intervalId);
      window.removeEventListener('focus', handleFocusOrVisibility);
      document.removeEventListener('visibilitychange', handleFocusOrVisibility);
    };
  }, [leaderRoomId, fetchJoinRequests]);

  // If a guest is waiting on the 403 pending approval screen, poll periodically so approval unlocks automatically.
  useEffect(() => {
    if (!roomId || roomError?.status !== 403 || !currentUser) {
      return;
    }

    const intervalId = setInterval(() => {
      setReloadTrigger((k) => k + 1);
    }, 5000);

    return () => clearInterval(intervalId);
  }, [roomId, roomError?.status, currentUser]);

  const updateRequest = async (memberId: string, approve: boolean) => {
    const targetRoomId = room?.id || roomId;
    setUpdatingMemberId(memberId);
    setRequestsError(null);
    try {
      if (approve) await roomService.approveJoinRequest(targetRoomId, memberId);
      else await roomService.rejectJoinRequest(targetRoomId, memberId);
      setJoinRequests((requests) => requests.filter((request) => request.memberId !== memberId));
      roomService.getRoom(targetRoomId).then((data) => setRoom(data)).catch(() => undefined);
    } catch (err: unknown) {
      setRequestsError((err as Error).message || 'Failed to update access request.');
    } finally {
      setUpdatingMemberId(null);
    }
  };

  const handleUploadSuccess = () => {
    setShowUploadModal(false);
    const targetRoomId = room?.id || roomId;
    roomService.getRoom(targetRoomId).then((data) => setRoom(data)).catch(() => undefined);
  };

  const handleLogout = () => {
    logout();
  };

  const isLeader = userRole === 'LEADER';
  const activeRoomId = room?.id || roomId;

  return (
    <div className="min-h-screen flex flex-col bg-[#0b0c0e] text-slate-100">
      {/* Top Navbar */}
      <Header
        user={currentUser}
        roomName={room?.name}
        role={room ? userRole : undefined}
        onOpenInvite={room ? () => setShowInviteModal(true) : undefined}
        onOpenUpload={room && isLeader ? () => setShowUploadModal(true) : undefined}
        onLogout={handleLogout}
        onOpenAuth={(mode) => {
          setAuthMode(mode || 'login');
          setShowAuthModal(true);
        }}
      />

      <main className="flex-1">
        {/* 1. Loading State */}
        {isLoadingRoom && (
          <div className="py-24 text-center">
            <Loader2 className="h-8 w-8 animate-spin text-[#ff4d2d] mx-auto mb-3" />
            <p className="text-xs text-slate-400">Loading event workspace...</p>
          </div>
        )}

        {/* 2. Error / Access Denied States */}
        {!isLoadingRoom && roomError && (
          <div className="max-w-lg mx-auto px-4 py-20 text-center">
            <div className="rounded-2xl border border-white/[0.1] bg-[#14171d] p-8 shadow-2xl">
              {roomError.status === 401 ? (
                <>
                  <div className="h-12 w-12 rounded-full bg-[#1a1e27] border border-white/[0.1] text-slate-200 flex items-center justify-center mx-auto mb-4">
                    <LogIn className="h-5 w-5 text-[#ff4d2d]" />
                  </div>
                  <h2 className="text-xl font-bold text-white tracking-tight">Sign in required</h2>
                  <p className="mt-2 text-xs text-slate-400 leading-relaxed">{roomError.message}</p>
                  <button
                    onClick={() => {
                      setAuthMode('login');
                      setShowAuthModal(true);
                    }}
                    className="mt-6 rounded-lg bg-[#ff4d2d] px-5 py-2.5 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                  >
                    Sign in to your account
                  </button>
                </>
              ) : roomError.status === 403 ? (
                <>
                  <div className="h-12 w-12 rounded-full bg-amber-500/10 text-amber-400 flex items-center justify-center mx-auto mb-4">
                    <Clock className="h-6 w-6" />
                  </div>
                  <h2 className="text-xl font-bold text-white tracking-tight">Access Pending Approval</h2>
                  <p className="mt-2 text-xs text-slate-400 leading-relaxed">{roomError.message}</p>
                  <div className="mt-6 flex flex-col sm:flex-row gap-2.5 justify-center">
                    <button
                      onClick={() => router.push('/')}
                      className="rounded-lg bg-[#1a1e27] border border-white/[0.1] px-4 py-2.5 text-xs font-medium text-slate-300 hover:bg-[#222834] transition-colors"
                    >
                      Return to home
                    </button>
                    <button
                      onClick={() => setReloadTrigger((k) => k + 1)}
                      className="inline-flex items-center justify-center gap-1.5 rounded-lg bg-[#1a1e27] border border-white/[0.1] px-4 py-2.5 text-xs font-medium text-slate-200 hover:bg-[#222834] transition-colors"
                    >
                      <RefreshCw className="h-3.5 w-3.5" />
                      <span>Check status</span>
                    </button>
                    <button
                      onClick={() => router.push(`/rooms/${roomId}/join`)}
                      className="rounded-lg bg-[#ff4d2d] px-4 py-2.5 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                    >
                      Request access via selfie
                    </button>
                  </div>
                </>
              ) : (
                <>
                  <div className="h-12 w-12 rounded-full bg-rose-500/10 text-rose-400 flex items-center justify-center mx-auto mb-4">
                    <AlertCircle className="h-6 w-6" />
                  </div>
                  <h2 className="text-xl font-bold text-white tracking-tight">Room Not Found</h2>
                  <p className="mt-2 text-xs text-slate-400 leading-relaxed">{roomError.message}</p>
                  <button
                    onClick={() => router.push('/')}
                    className="mt-6 rounded-lg bg-[#1a1e27] border border-white/[0.1] px-5 py-2.5 text-xs font-medium text-slate-200 hover:bg-[#222834] transition-colors"
                  >
                    Return to home
                  </button>
                </>
              )}
            </div>
          </div>
        )}

        {/* 3. Successful Room Workspace */}
        {!isLoadingRoom && !roomError && room && (
          <>
            {/* Room Header Banner */}
            <section className="border-b border-white/[0.08] bg-[#101319] py-7">
              <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
                <div className="flex flex-col md:flex-row md:items-center justify-between gap-5">
                  {/* Left Column: Room title & details */}
                  <div>
                    <button
                      onClick={() => router.push('/')}
                      className="inline-flex items-center gap-1.5 text-xs text-slate-400 hover:text-white transition-colors mb-2"
                    >
                      <ArrowLeft className="h-3.5 w-3.5" />
                      <span>All events</span>
                    </button>

                    <div className="flex items-center gap-3">
                      <h1 className="text-2xl sm:text-3xl font-bold text-white tracking-tight">
                        {room.name}
                      </h1>
                      {isLeader ? (
                        <span className="rounded bg-[#ff4d2d]/10 px-2.5 py-0.5 text-xs font-medium text-[#ff7054] border border-[#ff4d2d]/30">
                          Host view
                        </span>
                      ) : (
                        <span className="rounded bg-sky-500/10 px-2.5 py-0.5 text-xs font-medium text-sky-400 border border-sky-500/30">
                          Attendee view
                        </span>
                      )}
                    </div>

                    <div className="flex items-center gap-2 mt-2 text-xs text-slate-400">
                      <span>Invite code:</span>
                      <button
                        onClick={() => setShowInviteModal(true)}
                        className="font-mono text-white bg-[#1a1e27] hover:bg-[#222834] px-2 py-0.5 rounded border border-white/[0.1] transition-colors"
                        title="Click to view invite QR and share link"
                      >
                        {room.inviteCode}
                      </button>
                    </div>
                  </div>

                  {/* Right Column: Actions */}
                  <div className="flex flex-wrap items-center gap-2.5">
                    {isLeader && (
                      <button
                        onClick={() => {
                          if (room?.id) {
                            void fetchJoinRequests(room.id, true);
                          }
                          requestsSectionRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
                        }}
                        className={`inline-flex items-center gap-1.5 rounded-lg border px-3.5 py-2 text-xs font-medium transition-colors ${joinRequests.length > 0
                          ? 'border-amber-500/40 bg-amber-500/10 text-amber-200 hover:bg-amber-500/20'
                          : 'border-white/[0.1] bg-[#14171d] text-slate-200 hover:bg-[#1a1e27]'
                          }`}
                      >
                        <UserCheck className={`h-3.5 w-3.5 ${joinRequests.length > 0 ? 'text-amber-400' : 'text-slate-400'}`} />
                        <span>Access requests</span>
                        <span
                          className={`rounded px-1.5 py-0.5 text-[11px] font-mono ${joinRequests.length > 0
                            ? 'bg-amber-500/25 text-amber-200'
                            : 'bg-white/[0.08] text-slate-400'
                            }`}
                        >
                          {joinRequests.length}
                        </span>
                      </button>
                    )}

                    <button
                      onClick={() => setShowInviteModal(true)}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-white/[0.1] bg-[#14171d] px-3.5 py-2 text-xs font-medium text-slate-200 hover:bg-[#1a1e27] transition-colors"
                    >
                      <Share2 className="h-3.5 w-3.5 text-slate-400" />
                      <span>Invite / QR</span>
                    </button>

                    {isLeader && (
                      <button
                        onClick={() => setShowUploadModal(true)}
                        className="inline-flex items-center gap-1.5 rounded-lg bg-[#ff4d2d] px-3.5 py-2 text-xs font-medium text-white hover:bg-[#e03e1e] transition-colors"
                      >
                        <Upload className="h-3.5 w-3.5" />
                        <span>Upload photos</span>
                      </button>
                    )}
                  </div>
                </div>
              </div>
            </section>

            {/* Host Guest Access Requests Panel */}
            {isLeader && (
              <section ref={requestsSectionRef} className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 pt-6">
                <div
                  className={`rounded-xl border p-4 transition-colors ${joinRequests.length > 0
                    ? 'border-amber-500/35 bg-amber-500/5'
                    : 'border-white/[0.08] bg-[#101319]'
                    }`}
                >
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-2.5">
                      <UserCheck
                        className={`h-4 w-4 ${joinRequests.length > 0 ? 'text-amber-400' : 'text-slate-400'}`}
                      />
                      <div>
                        <h2 className="text-sm font-semibold text-white">
                          Guest access requests ({joinRequests.length})
                        </h2>
                        {joinRequests.length === 0 && !requestsError && (
                          <p className="text-xs text-slate-400 mt-0.5">
                            No pending requests right now. Guests who request access via selfie will appear here for you to admit.
                          </p>
                        )}
                      </div>
                    </div>

                    <button
                      onClick={() => room?.id && void fetchJoinRequests(room.id, true)}
                      disabled={isRefreshingRequests}
                      className="inline-flex items-center gap-1.5 rounded-lg border border-white/[0.1] bg-[#14171d] px-3 py-1.5 text-xs text-slate-300 hover:bg-[#1a1e27] hover:text-white transition-colors disabled:opacity-50"
                    >
                      <RefreshCw className={`h-3.5 w-3.5 ${isRefreshingRequests ? 'animate-spin' : ''}`} />
                      <span>{isRefreshingRequests ? 'Checking...' : 'Refresh'}</span>
                    </button>
                  </div>

                  {requestsError && (
                    <div className="mt-3 p-3 rounded-lg bg-rose-500/10 border border-rose-500/20 text-rose-300 text-xs flex items-center justify-between gap-3">
                      <div className="flex items-center gap-2">
                        <AlertCircle className="h-4 w-4 flex-shrink-0" />
                        <span>{requestsError}</span>
                      </div>
                      <button
                        onClick={() => room?.id && void fetchJoinRequests(room.id, true)}
                        className="text-xs font-medium text-white underline underline-offset-2"
                      >
                        Retry
                      </button>
                    </div>
                  )}

                  {joinRequests.length > 0 && (
                    <div className="mt-3 space-y-2">
                      {joinRequests.map((request) => {
                        const isUpdating = updatingMemberId === request.memberId;
                        return (
                          <div
                            key={request.memberId}
                            className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 rounded-lg border border-white/[0.06] bg-black/25 p-3"
                          >
                            <div>
                              <p className="text-sm font-medium text-slate-100">{request.displayName}</p>
                              <p className="text-xs text-slate-400">
                                {request.email}
                                {request.enrolledAt && (
                                  <span className="text-slate-500">
                                    {' · '}Requested {new Date(request.enrolledAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                                  </span>
                                )}
                              </p>
                            </div>
                            <div className="flex items-center gap-2">
                              <button
                                onClick={() => void updateRequest(request.memberId, false)}
                                disabled={isUpdating}
                                className="inline-flex items-center gap-1.5 rounded-md border border-white/15 px-3 py-1.5 text-xs font-medium text-slate-300 hover:bg-white/5 transition-colors disabled:opacity-50"
                              >
                                <X className="h-3.5 w-3.5" />
                                <span>Reject</span>
                              </button>
                              <button
                                onClick={() => void updateRequest(request.memberId, true)}
                                disabled={isUpdating}
                                className="inline-flex items-center gap-1.5 rounded-md bg-emerald-600 px-3.5 py-1.5 text-xs font-medium text-white hover:bg-emerald-500 transition-colors disabled:opacity-50"
                              >
                                {isUpdating ? (
                                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                ) : (
                                  <Check className="h-3.5 w-3.5" />
                                )}
                                <span>{isUpdating ? 'Saving...' : 'Admit'}</span>
                              </button>
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
              </section>
            )}

            {/* Gallery Workspace */}
            <RoomGallery
              roomId={activeRoomId}
              isLeader={isLeader}
              hasEnrolledFace={room.hasEnrolledFace}
              onOpenUpload={() => setShowUploadModal(true)}
              onEnrollSelfie={() => router.push(`/rooms/${encodeURIComponent(room.inviteCode)}/join`)}
            />
          </>
        )}
      </main>

      {/* Upload Photos Modal */}
      {showUploadModal && (
        <PhotoUploader
          roomId={activeRoomId}
          onUploadSuccess={handleUploadSuccess}
          onClose={() => setShowUploadModal(false)}
        />
      )}

      {/* Share / Invite Modal */}
      {showInviteModal && room && (
        <RoomInviteModal
          inviteCode={room.inviteCode}
          roomName={room.name}
          onClose={() => setShowInviteModal(false)}
        />
      )}

      {/* Auth Modal */}
      {showAuthModal && (
        <AuthModal
          initialMode={authMode}
          onSuccess={() => {
            setShowAuthModal(false);
            setReloadTrigger((k) => k + 1);
          }}
          onClose={() => setShowAuthModal(false)}
        />
      )}
    </div>
  );
}

export default function RoomWorkspacePage() {
  return (
    <Suspense
      fallback={
        <div className="min-h-screen flex items-center justify-center bg-[#0b0c0e] text-slate-300">
          <Loader2 className="h-6 w-6 animate-spin text-slate-400" />
        </div>
      }
    >
      <RoomWorkspaceContent />
    </Suspense>
  );
}
