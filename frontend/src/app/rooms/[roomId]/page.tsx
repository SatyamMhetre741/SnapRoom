'use client';

import React, { useState, useEffect, Suspense } from 'react';
import { useParams, useRouter } from 'next/navigation';
import {
  Share2,
  Upload,
  ArrowLeft,
  Loader2,
  AlertCircle,
  Clock,
  LogIn,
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

  useEffect(() => {
    if (room?.userRole === 'LEADER') {
      roomService.getJoinRequests(roomId).then(setJoinRequests).catch(() => setJoinRequests([]));
    }
  }, [room, roomId]);

  const updateRequest = async (memberId: string, approve: boolean) => {
    try {
      if (approve) await roomService.approveJoinRequest(roomId, memberId);
      else await roomService.rejectJoinRequest(roomId, memberId);
      setJoinRequests((requests) => requests.filter((request) => request.memberId !== memberId));
    } catch (err: unknown) {
      alert((err as Error).message || 'Failed to update request.');
    }
  };

  const handleUploadSuccess = () => {
    setShowUploadModal(false);
    roomService.getRoom(roomId).then((data) => setRoom(data)).catch(() => undefined);
  };

  const handleLogout = () => {
    logout();
  };

  const isLeader = userRole === 'LEADER';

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

            {/* Host Join Requests Bar */}
            {isLeader && joinRequests.length > 0 && (
              <section className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 pt-8">
                <div className="rounded-xl border border-amber-500/30 bg-amber-500/5 p-4">
                  <h2 className="text-sm font-semibold text-white">Join requests ({joinRequests.length})</h2>
                  <div className="mt-3 space-y-2">
                    {joinRequests.map((request) => (
                      <div
                        key={request.memberId}
                        className="flex items-center justify-between gap-3 rounded-lg bg-black/20 p-3"
                      >
                        <div>
                          <p className="text-sm text-slate-200">{request.displayName}</p>
                          <p className="text-xs text-slate-500">{request.email}</p>
                        </div>
                        <div className="flex gap-2">
                          <button
                            onClick={() => void updateRequest(request.memberId, false)}
                            className="rounded-md border border-white/10 px-3 py-1.5 text-xs text-slate-300 hover:bg-white/5"
                          >
                            Reject
                          </button>
                          <button
                            onClick={() => void updateRequest(request.memberId, true)}
                            className="rounded-md bg-emerald-600 px-3 py-1.5 text-xs text-white hover:bg-emerald-500"
                          >
                            Approve
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              </section>
            )}

            {/* Gallery Workspace */}
            <RoomGallery
              roomId={roomId}
              isLeader={isLeader}
              onOpenUpload={() => setShowUploadModal(true)}
            />
          </>
        )}
      </main>

      {/* Upload Photos Modal */}
      {showUploadModal && (
        <PhotoUploader
          roomId={roomId}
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
