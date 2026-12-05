-- ========================================================
-- CodeCollab - Sample Seed Data for MySQL
-- Default password for all seed users is: password123
-- ========================================================

USE codecollab_db;

-- Insert Seed Users
INSERT INTO users (id, full_name, email, password, role, created_at, updated_at) VALUES
(1, 'Demo Developer', 'demo@codecollab.io', '$2a$10$w09d84R8UjUe1L6tI/84veK6YJ3.YfLgR8eL3oP0yN8BvJzD4f2nS', 'ROLE_USER', NOW(), NOW()),
(2, 'Sarah Connor', 'sarah@codecollab.io', '$2a$10$w09d84R8UjUe1L6tI/84veK6YJ3.YfLgR8eL3oP0yN8BvJzD4f2nS', 'ROLE_USER', NOW(), NOW());

-- Insert Sample Projects
INSERT INTO projects (id, name, description, owner_id, created_at, updated_at) VALUES
(1, 'Data Structures & Algorithms', 'Common algorithms in Java including Binary Search, Tree Traversal, and Graph BFS.', 1, NOW(), NOW()),
(2, 'Python Data Processor', 'Automated data cleaning and frequency analysis script.', 1, NOW(), NOW());

-- Insert Sample Files
INSERT INTO project_files (id, file_name, file_path, content, language, project_id, created_at, updated_at) VALUES
(1, 'Main.java', '/Main.java', 'public class Main {\n    public static void main(String[] args) {\n        System.out.println("Hello, welcome to CodeCollab!");\n    }\n}\n', 'java', 1, NOW(), NOW()),
(2, 'BinarySearch.java', '/BinarySearch.java', 'public class BinarySearch {\n    public static int search(int[] arr, int target) {\n        int l = 0, r = arr.length - 1;\n        while (l <= r) {\n            int m = l + (r - l) / 2;\n            if (arr[m] == target) return m;\n            if (arr[m] < target) l = m + 1;\n            else r = m - 1;\n        }\n        return -1;\n    }\n}\n', 'java', 1, NOW(), NOW()),
(3, 'script.py', '/script.py', 'def greet(name):\n    return f"Welcome {name} to CodeCollab Python engine"\n\nprint(greet("Developer"))\n', 'python', 2, NOW(), NOW());

-- Insert Sample Collaboration Room
INSERT INTO collaboration_rooms (id, room_code, project_id, created_by_user_id, created_at, active) VALUES
(1, 'CC-DEMO99', 1, 1, NOW(), TRUE);
