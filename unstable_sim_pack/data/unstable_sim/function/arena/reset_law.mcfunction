# Law arena rollback, cloned in two slices from the backup box.
# Arena box:  100 60 -50 .. 200 90 50
# Backup box: -400 60 -50 .. -300 90 50   (build once, snapshot with the clone command in the README)
clone -400 60 -50 -350 90 50 100 60 -50 replace
clone -349 60 -50 -300 90 50 151 60 -50 replace
