// Lets pacman install into the user's home without root: it only asks whether it is root, and sets owners.
// Hooks and install scripts run without chroot: what is installed is seen at its usual place anyway.
typedef unsigned uid_t, gid_t;
uid_t geteuid(void) { return 0; }
uid_t getuid(void) { return 0; }
int chown(const char *p, uid_t u, gid_t g) { return 0; }
int lchown(const char *p, uid_t u, gid_t g) { return 0; }
int fchown(int f, uid_t u, gid_t g) { return 0; }
int fchownat(int d, const char *p, uid_t u, gid_t g, int f) { return 0; }
int chroot(const char *p) { return 0; }
